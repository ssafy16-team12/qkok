package com.team12.platform.question.classifier;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.team12.platform.question.classifier.AiBatchProcessor.ItemResult;
import com.team12.platform.question.classifier.QuestionPlacementTrace.Reason;
import com.team12.platform.question.classifier.SemanticCandidates.Choice;
import com.team12.platform.question.classifier.SemanticReview.Decision;
import com.team12.platform.question.classifier.SemanticReview.Question;

import lombok.RequiredArgsConstructor;

@Service
@Profile("classifier & !local")
@ConditionalOnProperty(name = "qkok.ai.gms.enabled", havingValue = "true")
@RequiredArgsConstructor
class SemanticPlacementService {
	private final JdbcClient jdbc;
	private final TransactionTemplate transactions;
	private final SemanticReviewService reviews;
	private final SemanticCandidates candidates;
	private final QuestionGroupPlacementRepository groups;
	private final ApplicationEventPublisher events;

	@Transactional(propagation = Propagation.NOT_SUPPORTED)
	void placeReady(long room) {
		var token = UUID.randomUUID();
		long start = System.nanoTime();
		var plan = transactions.execute(status -> reserve(room, token));
		if (plan == null) {
			return;
		}
		try {
			// 외부 응답 대기 중 DB 연결이나 행사 잠금을 보유하지 않는다.
			var results = reviews.review(plan.requests(), Duration.ofSeconds(25).minusNanos(System.nanoTime() - start));
			transactions.executeWithoutResult(status -> {
				if (!apply(room, token, plan, results)) {
					status.setRollbackOnly();
				}
			});
		} catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
		} finally {
			// 보류 또는 무효화된 질문은 다음 순회에 다시 확인한다. 다른 워커의 작업권은 건드리지 않는다.
			jdbc.sql("""
				UPDATE questions SET claim_token=NULL, lease_until=NULL
				WHERE chat_room_id=:room AND claim_token=:token
				""")
				.param("room", room).param("token", token).update();
		}
	}

	private Plan reserve(long room, UUID token) {
		var rows = ready(room, null);
		if (rows.isEmpty()) {
			return null;
		}
		var pending = new ArrayList<Row>();
		var newTopics = new ArrayList<Long>();
		var requests = new ArrayList<SemanticReview>();
		for (var row : rows) {
			var choice = candidates.choose(row.question(), row.vector(), newTopics);
			choice.request().ifPresent(requests::add);
			if (requests.isEmpty()) {
				// 최초 재판정 대상 앞까지는 순서가 확정되므로 재조회 없이 바로 저장한다.
				store(row.question(), choice, null);
			} else {
				pending.add(row);
				// 새 주제끼리 미리 비교하되 적용 시 DB에서 실제 대표를 다시 확인한다.
				if (choice.request().isEmpty() && choice.rule() == null) {
					newTopics.add(row.question().id());
				}
			}
		}
		if (requests.isEmpty()) {
			return null;
		}
		jdbc.sql("""
			UPDATE questions SET claim_token=:token, lease_until=clock_timestamp()+interval '30 seconds'
			WHERE chat_room_id=:room AND id IN (:ids)
			""").param("room", room).param("token", token)
			.param("ids", pending.stream().map(row -> row.question().id()).toList()).update();
		return new Plan(pending, requests);
	}

	private boolean apply(long room, UUID token, Plan plan, List<ItemResult<Decision>> results) {
		var current = ready(room, token);
		if (!plan.rows().equals(current)) {
			return false;
		}
		var decisions = new LinkedHashMap<Long, ItemResult<Decision>>();
		for (int i = 0; i < results.size(); i++) {
			decisions.put(plan.requests().get(i).question().id(), results.get(i));
		}
		for (var row : current) {
			var question = row.question();
			var result = decisions.get(question.id());
			var choice = candidates.choose(question, row.vector(), List.of());
			if (result instanceof ItemResult.Deferred<?>) {
				trace(question, choice, Reason.DEFERRED, null);
				break;
			}
			// 앞 질문으로 새 후보가 생기면 미판정과 거절을 구분한다. 확정된 앞부분만 커밋하고
			// 나머지는 다음 순회에서 저장된 벡터로 다시 계획한다. 호출 실패는 즉시 재시도하지 않는다.
			if (choice.request().isPresent() && (result == null
				|| result instanceof ItemResult.Success<Decision> success
					&& !success.value().covers(choice.request().get()))) {
				trace(question, choice, Reason.REPLAN, null);
				break;
			}
			int taken = jdbc.sql("""
				UPDATE questions SET claim_token=NULL, lease_until=NULL WHERE id=:id AND claim_token=:token
					AND lease_until>clock_timestamp() AND content_version=:version
				""").param("id", question.id()).param("token", token).param("version", question.version()).update();
			if (taken != 1) {
				return false;
			}
			store(question, choice, result);
		}
		return true;
	}

	private void store(Question question, Choice choice, ItemResult<Decision> result) {
		Decision decision = result instanceof ItemResult.Success<Decision> success ? success.value() : null;
		var match = choice.resolve(decision);
		groups.store(question.roomId(), question.id(), match);
		Reason reason;
		if (choice.rule() != null) {
			reason = Reason.RULE;
		} else if (choice.request().isEmpty()) {
			reason = Reason.NO_CANDIDATE;
		} else if (decision == null) {
			reason = Reason.REVIEW_FAILED;
		} else {
			reason = match == null ? Reason.REVIEW_DECLINED : Reason.REVIEW_MATCH;
		}
		trace(question, choice, reason, match == null ? null : match.id());
	}

	private void trace(Question question, Choice choice, Reason reason, Long matchedGroup) {
		events.publishEvent(new QuestionPlacementTrace.Event(question.roomId(), question.id(), reason,
			choice.nearest(), matchedGroup));
	}

	private List<Row> ready(long room, UUID owner) {
		jdbc.sql("SELECT pg_advisory_xact_lock(:room)").param("room", room).query((rs, n) -> true).single();
		var profile = jdbc.sql("SELECT embedding_profile FROM chat_rooms WHERE id=:room FOR SHARE")
			.param("room", room).query(String.class).optional();
		if (profile.filter(GmsEmbeddingProfile.LARGE.getProfileId()::equals).isEmpty()) {
			return List.of();
		}
		return jdbc.sql("""
			SELECT q.id, q.content_version, m.content,
				CASE WHEN q.stage='PENDING_EMBED' AND q.embedding_version=q.content_version
					AND q.embedding_profile=:profile AND
						(CASE WHEN CAST(:owner AS uuid) IS NULL
							THEN q.claim_token IS NULL OR q.lease_until<=statement_timestamp()
							ELSE q.claim_token=:owner AND q.lease_until>statement_timestamp() END)
					THEN q.embedding::text END AS vector
			FROM questions q JOIN chat_messages m ON m.id=q.chat_message_id AND m.chat_room_id=q.chat_room_id
			WHERE q.chat_room_id=:room AND q.stage IN ('CANDIDATE','PENDING_EMBED')
				AND q.status <> 'EXCLUDED' AND q.next_attempt_at<=statement_timestamp()
			ORDER BY q.id LIMIT 20 FOR UPDATE OF q
			""").param("room", room).param("profile", profile.get()).param("owner", owner)
			.query((rs, n) -> new Row(new Question(room, rs.getLong("id"), rs.getLong("content_version"),
				rs.getString("content")), rs.getString("vector")))
			.list().stream().takeWhile(row -> row.vector() != null).toList();
	}

	private record Row(Question question, String vector) {
	}

	private record Plan(List<Row> rows, List<SemanticReview> requests) {
	}
}
