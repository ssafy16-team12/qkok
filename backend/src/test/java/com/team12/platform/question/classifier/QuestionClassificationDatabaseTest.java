package com.team12.platform.question.classifier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.team12.platform.question.classifier.AiBatchProcessor.ItemResult;
import com.team12.platform.question.classifier.AiCallException.Reason;
import com.team12.platform.question.classifier.AiRetryPolicy.Stage;
import com.team12.platform.question.classifier.QuestionClassificationRepository.ClaimedBatch;
import com.team12.platform.question.classifier.QuestionClassificationRepository.SuccessStage;

import io.micrometer.core.instrument.MeterRegistry;

@ActiveProfiles("classifier")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class QuestionClassificationDatabaseTest {
	private static final String SCHEMA = "question_claim_" + UUID.randomUUID().toString().replace("-", "");
	private static long legacyQuestionId;

	@Autowired
	private JdbcTemplate database;

	@Autowired
	private QuestionClassificationRepository repository;

	@Autowired
	private QuestionClassificationBatchService batchService;

	@DynamicPropertySource
	static void configureSchema(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.hikari.connection-init-sql", () -> "SET search_path TO " + SCHEMA + ", public");
	}

	@BeforeAll
	static void migrateExistingQuestion(
		@Autowired
		JdbcTemplate database,
		@Autowired
		DataSource dataSource) {
		database.execute("CREATE SCHEMA " + SCHEMA);
		database.execute("CREATE EXTENSION IF NOT EXISTS vector WITH SCHEMA public");
		new ResourceDatabasePopulator(new ClassPathResource("db/migration/V2__create_core_schema.sql"))
			.execute(dataSource);
		long roomId = insertRoom(database);
		legacyQuestionId = database.queryForObject("""
			INSERT INTO questions (chat_room_id, chat_message_id, user_id, status, confidence)
			SELECT chat_room_id, id, user_id, 'HOST_EDITED', 0.5 FROM chat_messages WHERE id = ?
			RETURNING id
			""", Long.class, insertChat(database, roomId));
		new ResourceDatabasePopulator(new ClassPathResource("db/migration/V3__add_question_classification_claims.sql"),
			new ClassPathResource("db/migration/V4__add_question_group_embeddings.sql"))
			.execute(dataSource);
	}

	@AfterAll
	static void dropSchema(
		@Autowired
		JdbcTemplate database) {
		database.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
	}

	@Test
	void preservesExistingQuestionAndLeavesItsProcessingStageUnset() {
		Map<String, Object> row = database.queryForMap("""
			SELECT status, confidence, stage, attempts, content_version FROM questions WHERE id = ?
			""", legacyQuestionId);
		assertThat(row).containsEntry("status", "HOST_EDITED").containsEntry("confidence", 0.5f)
			.containsEntry("stage", null).containsEntry("attempts", 0).containsEntry("content_version", 0L);
	}

	@Test
	void workersClaimDisjointQuestionsInTheSameRoomAndStage() throws Exception {
		long roomId = insertRoom(database);
		long firstId = addQuestion(roomId, "CANDIDATE");
		long secondId = addQuestion(roomId, "CANDIDATE");
		addQuestion(roomId, "PENDING_EMBED");
		long otherRoom = insertRoom(database);
		addQuestion(otherRoom, "CANDIDATE");
		CountDownLatch start = new CountDownLatch(1);

		try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
			var first = workers.submit(() -> {
				start.await();
				return repository.claim(roomId, Stage.LLM, 1);
			});
			var second = workers.submit(() -> {
				start.await();
				return repository.claim(roomId, Stage.LLM, 1);
			});
			start.countDown();
			var firstAttempt = first.get(5, TimeUnit.SECONDS);
			var secondAttempt = second.get(5, TimeUnit.SECONDS);
			assertThat(firstAttempt.isPresent() || secondAttempt.isPresent()).isTrue();
			// 잠금 경합으로 건너뛴 작업은 다음 순회에서 다시 선점합니다.
			var one = firstAttempt.or(() -> repository.claim(roomId, Stage.LLM, 1)).orElseThrow();
			var two = secondAttempt.or(() -> repository.claim(roomId, Stage.LLM, 1)).orElseThrow();
			assertThat(one.token()).isNotEqualTo(two.token());
			assertThat(List.of(one.questions().getFirst().id(), two.questions().getFirst().id()))
				.containsExactlyInAnyOrder(firstId, secondId);
			assertThat(repository.claim(roomId, Stage.LLM, 1)).isEmpty();
			repository.releaseUnstarted(one);
			var replacement = repository.claim(roomId, Stage.LLM, 1).orElseThrow();
			assertThat(replacement.questions()).isEqualTo(one.questions());
			assertThat(accept(one)).isZero();
			assertThat(accept(replacement)).isOne();
			assertThat(accept(replacement)).isZero();
			assertThat(accept(two)).isOne();
		}
		assertThat(repository.claim(roomId, Stage.EMBEDDING, 1)).isPresent();
		assertThat(repository.claim(otherRoom, Stage.LLM, 1)).isPresent();
	}

	@Test
	void discoveryBalancesRoomsAndSkipsOnlyClaimedOrDelayedQuestions() {
		long delayedRoom = insertRoom(database);
		long delayed = addQuestion(delayedRoom, "CANDIDATE");
		database.update("UPDATE questions SET next_attempt_at = clock_timestamp() + INTERVAL '1 hour' WHERE id = ?",
			delayed);
		long claimedRoom = insertRoom(database);
		long claimed = addQuestion(claimedRoom, "CANDIDATE");
		addQuestion(claimedRoom, "CANDIDATE");
		assertThat(repository.claim(claimedRoom, Stage.LLM, 1)).isPresent();
		long readyRoom = insertRoom(database);
		addQuestion(readyRoom, "PENDING_EMBED");

		assertThat(repository.findNextRunnableRoom(delayedRoom - 1, List.of()).orElseThrow().roomId())
			.isEqualTo(claimedRoom);

		assertThat(repository.claim(claimedRoom, Stage.LLM, 1)).isPresent();
		assertThat(repository.findNextRunnableRoom(delayedRoom - 1, List.of()).orElseThrow().roomId())
			.isEqualTo(readyRoom);
		expire(claimed);
		assertThat(repository.findNextRunnableRoom(delayedRoom - 1, List.of()).orElseThrow().roomId())
			.isEqualTo(claimedRoom);
		assertThat(repository.findNextRunnableRoom(delayedRoom - 1, List.of(claimedRoom)).orElseThrow().roomId())
			.isEqualTo(readyRoom);
		assertThat(repository.findNextRunnableRoom(claimedRoom, List.of()).orElseThrow().roomId()).isEqualTo(readyRoom);
	}

	@Test
	void protectsResultsAfterExpirationReclaimAndContentChange() {
		long roomId = insertRoom(database);
		long id = addQuestion(roomId, "CANDIDATE");
		var first = repository.claim(roomId, Stage.LLM, 1).orElseThrow();
		expire(id);
		assertThat(accept(first)).isZero();

		var second = repository.claim(roomId, Stage.LLM, 1).orElseThrow();
		assertThat(second.token()).isNotEqualTo(first.token());
		assertThat(accept(first)).isZero();
		database.update("UPDATE questions SET content_version = content_version + 1 WHERE id = ?", id);
		assertThat(accept(second)).isZero();
		assertThat(stage(id)).isEqualTo("CANDIDATE");
	}

	@Test
	void rejectsAResultIfTheQuestionStageHasChanged() {
		long roomId = insertRoom(database);
		long id = addQuestion(roomId, "CANDIDATE");
		var batch = repository.claim(roomId, Stage.LLM, 1).orElseThrow();
		database.update("UPDATE questions SET stage = 'REJECTED' WHERE id = ?", id);

		assertThat(accept(batch)).isZero();
		assertThat(stage(id)).isEqualTo("REJECTED");
	}

	@Test
	void recordsRetryDelaysAndClosesAnExpiredFinalAttempt() {
		long roomId = insertRoom(database);
		long id = addQuestion(roomId, "CANDIDATE");
		var batch = repository.claim(roomId, Stage.LLM, 1).orElseThrow();
		assertThat(repository.complete(batch, List.of(new ItemResult.Failure<Boolean>(Reason.TRANSIENT)),
			(question, value) -> SuccessStage.PENDING_EMBED)).isEqualTo(1);
		assertThat(database.queryForMap("""
			SELECT attempts, claim_token, last_error_code, next_attempt_at > clock_timestamp() AS waiting
			FROM questions WHERE id = ?
			""", id)).containsEntry("attempts", 1).containsEntry("claim_token", null)
			.containsEntry("last_error_code", "TRANSIENT").containsEntry("waiting", true);

		database.update("UPDATE questions SET attempts = 2, next_attempt_at = clock_timestamp() WHERE id = ?", id);
		assertThat(repository.claim(roomId, Stage.LLM, 1)).isPresent();
		expire(id);
		assertThat(repository.claim(roomId, Stage.LLM, 1)).isEmpty();
		assertThat(stage(id)).isEqualTo("UNVERIFIED");
	}

	@Test
	void performsTheExternalCallOutsideTheDatabaseTransaction() {
		long roomId = insertRoom(database);
		long id = addQuestion(roomId, "CANDIDATE");

		int applied = batchService.process(roomId, Stage.LLM, 1, (batch, limit) -> {
			assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
			assertThat(limit).isPositive().isLessThanOrEqualTo(Duration.ofSeconds(20));
			return List.of(true);
		}, (question, result) -> {
			assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
			return SuccessStage.PENDING_EMBED;
		});

		assertThat(applied).isEqualTo(1);
		assertThat(stage(id)).isEqualTo("PENDING_EMBED");
	}

	@Test
	void commitsCompletedItemsAndDefersTheRestInSmallerBatchesWhenTimeRunsOut() {
		long roomId = insertRoom(database);
		long first = addQuestion(roomId, "CANDIDATE");
		long second = addQuestion(roomId, "CANDIDATE");
		long third = addQuestion(roomId, "CANDIDATE");
		long fourth = addQuestion(roomId, "CANDIDATE");
		AtomicLong elapsed = new AtomicLong();
		var service = new QuestionClassificationBatchService(repository,
			() -> elapsed.getAndAdd(Duration.ofMillis(100).toNanos()));
		List<Duration> timeouts = new ArrayList<>();

		int applied = service.process(roomId, Stage.LLM, 4, (questions, limit) -> {
			timeouts.add(limit);
			if (questions.size() == 4) {
				elapsed.set(Duration.ofSeconds(18).toNanos());
				throw new AiCallException(Reason.INPUT_ERROR);
			}
			elapsed.set(Duration.ofMillis(24_950).toNanos());
			return List.of(true, false);
		}, (question, result) -> result ? SuccessStage.PENDING_EMBED : SuccessStage.REJECTED);

		assertThat(applied).isEqualTo(4);
		assertThat(timeouts).containsExactly(Duration.ofSeconds(20), Duration.ofMillis(6900));
		assertThat(stage(first)).isEqualTo("PENDING_EMBED");
		assertThat(stage(second)).isEqualTo("REJECTED");
		for (long id : List.of(third, fourth)) {
			assertThat(database.queryForMap("""
				SELECT stage, attempts, retry_batch_limit, last_error_code FROM questions WHERE id = ?
				""", id)).containsEntry("stage", "CANDIDATE").containsEntry("attempts", 0)
				.containsEntry("retry_batch_limit", 1).containsEntry("last_error_code", null);
		}
		assertThat(repository.claim(roomId, Stage.LLM, 4).orElseThrow().questions())
			.extracting(QuestionClassificationRepository.ClaimedQuestion::id).containsExactly(third);
	}

	@Autowired
	private MeterRegistry metrics;

	@Test
	void countsCommittedTerminalFailuresOnlyOnceAndIgnoresRetries() {
		long room = insertRoom(database);
		for (Stage stage : Stage.values()) {
			String initial = stage == Stage.LLM ? "CANDIDATE" : "PENDING_EMBED";
			long id = addQuestion(room, initial);
			double before = failures(stage, "TRANSIENT");
			List<ItemResult<Boolean>> failure = List.of(new ItemResult.Failure<>(Reason.TRANSIENT));
			var retry = repository.claim(room, stage, 1).orElseThrow();
			repository.complete(retry, failure, (q, v) -> SuccessStage.PENDING_EMBED);
			assertThat(failures(stage, "TRANSIENT")).isEqualTo(before);
			database.update("UPDATE questions SET attempts = ?, next_attempt_at = now() WHERE id = ?",
				stage.maxAttempts() - 1, id);
			var last = repository.claim(room, stage, 1).orElseThrow();
			for (int delivery = 0; delivery < 2; delivery++) {
				repository.complete(last, failure, (q, v) -> SuccessStage.PENDING_EMBED);
			}
			assertThat(stage(id)).isEqualTo(stage.failureState().name());
			assertThat(failures(stage, "TRANSIENT")).isEqualTo(before + 1);
		}
	}

	@Test
	void reportsTheNumberOfExpiredFinalClaimsAndSkipsRollback() {
		long room = insertRoom(database);
		long one = addQuestion(room, "CANDIDATE");
		long two = addQuestion(room, "CANDIDATE");
		database.update("UPDATE questions SET attempts = 2 WHERE chat_room_id = ?", room);
		double rejected = failures(Stage.LLM, "INPUT_ERROR");
		var batch = repository.claim(room, Stage.LLM, 2).orElseThrow();
		assertThatThrownBy(() -> repository.<Boolean>complete(batch,
			List.of(new ItemResult.Failure<>(Reason.INPUT_ERROR), new ItemResult.Success<>(true)),
			(q, v) -> {
				throw new IllegalStateException("rollback");
			})).isInstanceOf(IllegalStateException.class);
		assertThat(failures(Stage.LLM, "INPUT_ERROR")).isEqualTo(rejected);
		assertThat(stage(one)).isEqualTo("CANDIDATE");
		double before = failures(Stage.LLM, "LEASE_EXPIRED");
		expire(one);
		expire(two);
		assertThat(repository.claim(room, Stage.LLM, 2)).isEmpty();
		assertThat(repository.claim(room, Stage.LLM, 2)).isEmpty();
		assertThat(failures(Stage.LLM, "LEASE_EXPIRED")).isEqualTo(before + 2);
	}

	private double failures(Stage stage, String reason) {
		return metrics.counter(QuestionFailureAlerts.METRIC, "stage", stage.name(), "reason", reason).count();
	}

	private int accept(ClaimedBatch batch) {
		return repository.complete(batch, List.of(new ItemResult.Success<>(true)),
			(question, result) -> SuccessStage.PENDING_EMBED);
	}

	private void expire(long id) {
		database.update("UPDATE questions SET lease_until = clock_timestamp() - INTERVAL '1 second' WHERE id = ?", id);
	}

	private String stage(long id) {
		return database.queryForObject("SELECT stage FROM questions WHERE id = ?", String.class, id);
	}

	private long addQuestion(long roomId, String stage) {
		return database.queryForObject("""
			INSERT INTO questions (chat_room_id, chat_message_id, user_id, status, stage)
			SELECT chat_room_id, id, user_id, 'AUTO', ? FROM chat_messages WHERE id = ?
			RETURNING id
			""", Long.class, stage, insertChat(database, roomId));
	}

	private static long insertRoom(JdbcTemplate database) {
		long hostId = database.queryForObject("""
			INSERT INTO users (provider, provider_subject, nickname) VALUES ('google', ?, '테스트 호스트')
			RETURNING id
			""", Long.class, UUID.randomUUID().toString());
		return database.queryForObject("""
			INSERT INTO chat_rooms (host_id, title, join_code) VALUES (?, 'QA 테스트', ?)
			RETURNING id
			""", Long.class, hostId, "QA-" + hostId);
	}

	private static long insertChat(JdbcTemplate database, long roomId) {
		return database.queryForObject("""
			INSERT INTO chat_messages (chat_room_id, chat_seq, user_id, content, client_msg_id, received_at)
			SELECT r.id, COALESCE((SELECT MAX(chat_seq) FROM chat_messages WHERE chat_room_id = r.id), 0) + 1,
				r.host_id, '언제 시작하나요?', ?, clock_timestamp()
			FROM chat_rooms r WHERE r.id = ?
			RETURNING id
			""", Long.class, UUID.randomUUID().toString(), roomId);
	}
}
