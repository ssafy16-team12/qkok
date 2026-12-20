package com.team12.platform.question.classifier;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiFunction;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.team12.platform.question.classifier.AiBatchProcessor.ItemResult;
import com.team12.platform.question.classifier.AiCallException.Reason;
import com.team12.platform.question.classifier.AiRetryPolicy.Decision;
import com.team12.platform.question.classifier.AiRetryPolicy.Stage;
import com.team12.platform.question.classifier.QuestionFailureAlerts.TerminalFailure;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@Repository
@Profile("classifier")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class QuestionClassificationRepository {
	private static final int LEASE_SECONDS = 30;
	private static final String EXCLUDED_STATUS = "EXCLUDED";

	private final JdbcClient jdbc;
	private final ApplicationEventPublisher events;
	private final AiRetryPolicy retryPolicy = new AiRetryPolicy();

	// 실행 중인 작업이 가장 적은 행사부터, 같은 수라면 직전 행사 다음부터 순환합니다.
	Optional<NextWork> findNextRunnableRoom(long afterRoomId, List<Long> runningRooms) {
		return jdbc.sql("""
			WITH running AS (
				SELECT room_id, count(*) AS slots FROM unnest(:runningRooms) AS r(room_id) GROUP BY room_id
			)
			SELECT q.chat_room_id, q.stage, q.stage = 'PENDING_EMBED' AND q.embedding_version = q.content_version
				AND q.embedding_profile = room.embedding_profile AS buffered
			FROM questions q JOIN chat_rooms room ON room.id = q.chat_room_id
			LEFT JOIN running r ON r.room_id = q.chat_room_id
			WHERE room.embedding_profile IN (:profiles)
				AND q.stage IN ('CANDIDATE', 'PENDING_EMBED') AND q.status <> :excluded
				AND (q.lease_until IS NULL OR q.lease_until <= statement_timestamp())
				AND (q.next_attempt_at <= statement_timestamp() OR q.lease_until IS NOT NULL)
				AND (q.stage = 'CANDIDATE' OR q.embedding_version IS DISTINCT FROM q.content_version
					OR q.embedding_profile IS DISTINCT FROM room.embedding_profile OR NOT EXISTS (
					SELECT 1 FROM questions earlier
					WHERE earlier.chat_room_id = q.chat_room_id AND earlier.id < q.id
						AND earlier.stage IN ('CANDIDATE', 'PENDING_EMBED') AND earlier.status <> :excluded
						AND earlier.next_attempt_at <= statement_timestamp()
				))
			ORDER BY COALESCE(r.slots, 0), q.chat_room_id <= :afterRoomId, q.chat_room_id, q.id
			LIMIT 1
			""")
			.param("profiles",
				List.of(GmsEmbeddingProfile.SMALL.getProfileId(), GmsEmbeddingProfile.LARGE.getProfileId()))
			.param("afterRoomId", afterRoomId).param("excluded", EXCLUDED_STATUS)
			.param("runningRooms", new SqlArrayValue("bigint", runningRooms.toArray()))
			.query((row, index) -> new NextWork(row.getLong("chat_room_id"),
				"CANDIDATE".equals(row.getString("stage")) ? Stage.LLM : Stage.EMBEDDING, row.getBoolean("buffered")))
			.optional();
	}

	record NextWork(long roomId, Stage stage, boolean buffered) {
	}

	@Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED)
	public Optional<ClaimedBatch> claim(long roomId, Stage stage, int maximumBatchSize) {
		if (maximumBatchSize < 1) {
			throw new IllegalArgumentException("분류 묶음 크기는 1 이상이어야 합니다.");
		}
		String questionStage = questionStage(stage);
		// 배정 스레드가 한 행사 잠금을 기다리느라 다른 행사까지 멈추지 않게 합니다.
		boolean locked = jdbc.sql("SELECT pg_try_advisory_xact_lock(:roomId)")
			.param("roomId", roomId).query(Boolean.class).single();
		if (!locked) {
			return Optional.empty();
		}

		closeExhaustedClaims(roomId, stage, questionStage);
		UUID token = UUID.randomUUID();
		List<ClaimedQuestion> questions = jdbc.sql("""
			WITH candidates AS (
				SELECT id, retry_batch_limit
				FROM questions
				WHERE chat_room_id = :roomId AND stage = :stage AND status <> :excluded
					AND next_attempt_at <= clock_timestamp()
					AND (lease_until IS NULL OR lease_until <= clock_timestamp())
					AND attempts < :maxAttempts
					AND (stage = 'CANDIDATE' OR embedding_version IS DISTINCT FROM content_version
						OR embedding_profile IS DISTINCT FROM (
							SELECT embedding_profile FROM chat_rooms WHERE id = :roomId
						))
				ORDER BY id
				LIMIT :maximum
			), selected AS (
				SELECT id FROM candidates ORDER BY id
				LIMIT (SELECT LEAST(:maximum, COALESCE(MIN(retry_batch_limit), :maximum)) FROM candidates)
			), claimed AS (
				UPDATE questions q
				SET claim_token = :token, lease_until = clock_timestamp() + :leaseSeconds * INTERVAL '1 second',
					attempts = attempts + 1
				FROM selected
				WHERE q.id = selected.id
				RETURNING q.id, q.content_version, q.attempts
			)
			SELECT id, content_version, attempts FROM claimed ORDER BY id
			""")
			.param("roomId", roomId).param("stage", questionStage).param("maximum", maximumBatchSize)
			.param("excluded", EXCLUDED_STATUS).param("maxAttempts", stage.maxAttempts())
			.param("token", token).param("leaseSeconds", LEASE_SECONDS)
			.query((row, index) -> new ClaimedQuestion(row.getLong("id"), row.getLong("content_version"),
				row.getInt("attempts")))
			.list();
		return questions.isEmpty() ? Optional.empty() : Optional.of(new ClaimedBatch(roomId, stage, token, questions));
	}

	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public void releaseUnstarted(ClaimedBatch batch) {
		jdbc.sql("""
			UPDATE questions SET claim_token = NULL, lease_until = NULL, attempts = attempts - 1
			WHERE chat_room_id = :roomId AND stage = :stage AND claim_token = :token
			""").param("roomId", batch.roomId()).param("stage", questionStage(batch.stage()))
			.param("token", batch.token()).update();
	}

	private void closeExhaustedClaims(long roomId, Stage stage, String questionStage) {
		int expired = jdbc.sql("""
			UPDATE questions
			SET stage = :failedStage, attempts = 0, claim_token = NULL, lease_until = NULL,
				next_attempt_at = clock_timestamp(), last_error_code = 'LEASE_EXPIRED', retry_batch_limit = NULL
			WHERE chat_room_id = :roomId AND stage = :stage AND status <> :excluded
				AND lease_until <= clock_timestamp() AND attempts >= :maxAttempts
			""")
			.param("failedStage", stage.failureState().name()).param("roomId", roomId).param("stage", questionStage)
			.param("excluded", EXCLUDED_STATUS).param("maxAttempts", stage.maxAttempts())
			.update();
		if (expired > 0) {
			events.publishEvent(new TerminalFailure(roomId, stage, "LEASE_EXPIRED", expired));
		}
	}

	/**
		* 성공 반영 함수는 같은 트랜잭션에서 결과를 저장하고 다음 단계를 반환합니다.
		* 질문의 기존 작업권을 검증한 항목에만 이 함수를 호출합니다.
		*/
	@Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED)
	public <O> int complete(ClaimedBatch batch, List<ItemResult<O>> results,
		BiFunction<ClaimedQuestion, O, SuccessStage> onSuccess) {
		if (batch.questions().size() != results.size()) {
			throw new IllegalArgumentException("선점한 질문 수와 반영할 결과 수가 다릅니다.");
		}
		jdbc.sql("SELECT pg_advisory_xact_lock(:roomId)")
			.param("roomId", batch.roomId()).query((row, index) -> true).single();

		int applied = 0;
		for (int index = 0; index < results.size(); index++) {
			ClaimedQuestion question = batch.questions().get(index);
			if (!takeForCompletion(batch, question)) {
				continue;
			}
			switch (results.get(index)) {
				case ItemResult.Success<O> success -> {
					SuccessStage next = onSuccess.apply(question, success.value());
					checkSuccessStage(batch.stage(), next);
					moveToStage(question.id(), next.name(), null);
				}
				case ItemResult.Failure<O> failure -> applyFailure(batch, question, failure.reason());
				case ItemResult.Deferred<O> deferred -> defer(question.id(), deferred.nextBatchLimit());
			}
			applied++;
		}
		return applied;
	}

	private boolean takeForCompletion(ClaimedBatch batch, ClaimedQuestion question) {
		return jdbc.sql("""
			UPDATE questions SET claim_token = NULL, lease_until = NULL
			WHERE id = :id AND chat_room_id = :roomId AND status <> :excluded AND stage = :stage
				AND claim_token = :token AND content_version = :version AND lease_until > clock_timestamp()
			""")
			.param("id", question.id()).param("roomId", batch.roomId()).param("stage", questionStage(batch.stage()))
			.param("excluded", EXCLUDED_STATUS).param("token", batch.token())
			.param("version", question.contentVersion())
			.update() == 1;
	}

	private void applyFailure(ClaimedBatch batch, ClaimedQuestion question, Reason reason) {
		switch (retryPolicy.decide(batch.stage(), question.attempts(), reason)) {
			case Decision.Stop stop -> {
				moveToStage(question.id(), stop.state().name(), reason.name());
				events.publishEvent(new TerminalFailure(batch.roomId(), batch.stage(), reason.name(), 1));
			}
			case Decision.Retry retry -> jdbc.sql("""
				UPDATE questions
				SET next_attempt_at = clock_timestamp() + :delaySeconds * INTERVAL '1 second',
					last_error_code = :error
				WHERE id = :id
				""")
				.param("delaySeconds", retry.delay().toSeconds()).param("error", reason.name())
				.param("id", question.id()).update();
		}
	}

	private void defer(long id, int nextBatchLimit) {
		jdbc.sql("""
			UPDATE questions
			SET attempts = attempts - 1, retry_batch_limit = :limit, next_attempt_at = clock_timestamp()
			WHERE id = :id
			""")
			.param("id", id).param("limit", nextBatchLimit).update();
	}

	private void moveToStage(long id, String stage, String error) {
		jdbc.sql("""
			UPDATE questions
			SET stage = :stage, attempts = 0, next_attempt_at = clock_timestamp(), last_error_code = :error,
				retry_batch_limit = NULL
			WHERE id = :id
			""")
			.param("id", id).param("stage", stage).param("error", error).update();
	}

	private static void checkSuccessStage(Stage stage, SuccessStage next) {
		boolean valid = switch (stage) {
			case LLM -> next == SuccessStage.PENDING_EMBED || next == SuccessStage.REJECTED;
			case EMBEDDING -> next == SuccessStage.PENDING_EMBED;
		};
		if (!valid) {
			throw new IllegalArgumentException("처리 단계에 맞지 않는 분류 결과입니다.");
		}
	}

	private static String questionStage(Stage stage) {
		return switch (stage) {
			case LLM -> "CANDIDATE";
			case EMBEDDING -> "PENDING_EMBED";
		};
	}

	public enum SuccessStage {
		PENDING_EMBED,
		REJECTED
	}

	public record ClaimedBatch(long roomId, Stage stage, UUID token, List<ClaimedQuestion> questions) {
		public ClaimedBatch {
			questions = List.copyOf(questions);
		}
	}

	public record ClaimedQuestion(long id, long contentVersion, int attempts) {
	}
}
