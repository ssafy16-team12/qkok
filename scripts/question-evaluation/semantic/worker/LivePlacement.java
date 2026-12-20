package com.team12.platform.question.classifier;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import com.team12.platform.question.classifier.QuestionGroupMatcher.Match;
import com.team12.platform.question.classifier.ReviewClient.Option;
import com.team12.platform.question.classifier.ReviewClient.Query;
import com.team12.platform.question.classifier.ReviewClient.Verdict;

/** 격리된 시험 DB 전용. 실제 편입 SQL로 후보를 계획하고 그 트랜잭션은 항상 롤백한다. */
@Component
final class LivePlacement {
	private static final Set<Long> ACTIVE = ConcurrentHashMap.newKeySet();
	private final JdbcClient jdbc;
	private final TransactionTemplate transaction;
	private final ReviewClient client;

	LivePlacement(JdbcClient jdbc, TransactionTemplate transaction, ReviewClient client) {
		this.jdbc = jdbc;
		this.transaction = transaction;
		this.client = client;
	}

	static Object[] activeRooms() {
		return ACTIVE.toArray();
	}

	void schedule(long room, QuestionGroupPlacementRepository repo) {
		if (!ACTIVE.add(room)) {
			return;
		}
		Thread.startVirtualThread(() -> {
			try {
				while (process(room, repo)) {
					// 외부 응답을 기다리는 동안 준비된 다음 구간까지 소진한다.
				}
			} catch (RuntimeException error) {
				System.out.println("QA_PLACEMENT_ERROR " + error.getClass().getSimpleName());
			} finally {
				ACTIVE.remove(room);
			}
		});
	}

	private record Row(long id, long version, String text, String vector) {}
	private record Plan(List<Row> rows, List<Query> queries) {}

	private boolean process(long room, QuestionGroupPlacementRepository repo) {
		Plan plan = transaction.execute(tx -> {
			tx.setRollbackOnly();
			var rows = ready(room);
			var queries = new ArrayList<Query>();
			for (Row row : rows) {
				place(room, repo, row, queries, Map.of());
			}
			return new Plan(rows, queries);
		});
		if (plan.rows().isEmpty()) {
			return false;
		}
		var results = new HashMap<Long, Verdict>();
		try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
			var requests = new ArrayList<CompletableFuture<List<Verdict>>>();
			var queries = plan.queries();
			for (int start = 0; start < queries.size(); start += 5) {
				var batch = queries.subList(start, Math.min(start + 5, queries.size()));
				requests.add(CompletableFuture.supplyAsync(() -> client.review(batch), executor));
			}
			for (var request : requests) {
				request.join().forEach(v -> results.put(v.request().id(), v));
			}
		}
		return transaction.execute(tx -> {
			var rows = ready(room);
			int count = plan.rows().size();
			if (rows.size() < count || !rows.subList(0, count).equals(plan.rows())) {
				System.out.println("QA_REPLAN");
				return false;
			}
			for (Row row : plan.rows()) {
				place(room, repo, row, null, results);
			}
			return true;
		});
	}

	private List<Row> ready(long room) {
		jdbc.sql("SELECT pg_advisory_xact_lock(:room)").param("room", room).query((rs, n) -> true).single();
		jdbc.sql("SELECT id FROM chat_rooms WHERE id=:room FOR SHARE").param("room", room).query(Long.class).single();
		return jdbc.sql("""
			SELECT q.id, q.content_version, m.content,
				CASE WHEN q.stage='PENDING_EMBED' AND q.embedding_version=q.content_version
					AND q.embedding_profile=:profile AND q.claim_token IS NULL THEN q.embedding::text END AS vector
			FROM questions q JOIN chat_messages m ON m.id=q.chat_message_id AND m.chat_room_id=q.chat_room_id
			WHERE q.chat_room_id=:room AND q.stage IN ('CANDIDATE','PENDING_EMBED')
				AND q.status <> 'EXCLUDED' AND q.next_attempt_at <= statement_timestamp()
			ORDER BY q.id LIMIT 20 FOR UPDATE OF q
			""").param("profile", GmsQuestionModels.EMBEDDING_PROFILE).param("room", room)
			.query((rs, n) -> new Row(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4)))
			.list().stream().takeWhile(row -> row.vector() != null).toList();
	}

	private record Member(long group, long id, long version, String text, boolean representative) {}

	private Map<Long, Option> compatible(long room, Row row, List<Match> top) {
		var options = new HashMap<Long, Option>();
		if (top.isEmpty()) {
			return options;
		}
		var members = jdbc.sql("""
			SELECT g.id, q.id, q.content_version, m.content, q.id=g.representative_question_id
			FROM question_groups g JOIN questions q ON q.group_id=g.id AND q.chat_room_id=g.chat_room_id
			JOIN chat_messages m ON m.id=q.chat_message_id AND m.chat_room_id=q.chat_room_id
			WHERE g.chat_room_id=:room AND g.id IN (:ids) AND g.status IN ('OPEN','ANSWERING')
				AND q.stage='GROUPED' AND q.status <> 'EXCLUDED'
			""").param("room", room).param("ids", top.stream().map(Match::id).toList())
			.query((rs, n) -> new Member(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getString(4), rs.getBoolean(5))).list();
		var guard = Rejection.of(row.text());
		for (Member member : members) {
			if (member.representative()) {
				options.put(member.group(), new Option(member.id(), member.text(), member.version()));
			}
		}
		for (Member member : members) {
			if (guard.blocks(Rejection.of(member.text()))) {
				options.remove(member.group());
			}
		}
		return options;
	}

	private void place(long room, QuestionGroupPlacementRepository repo, Row row,
		List<Query> planning, Map<Long, Verdict> results) {
		var ranked = repo.findMatches(room, row.vector());
		var top = ranked.stream().limit(3).filter(m -> m.score() >= 0.35 && m.text() != null).toList();
		var byGroup = compatible(room, row, top);
		var options = top.stream().filter(m -> byGroup.containsKey(m.id())).map(m -> byGroup.get(m.id())).toList();
		var match = QuestionGroupMatcher.choose(row.text(), ranked);
		if (match == null || !byGroup.containsKey(match.id())) {
			match = null;
			var query = new Query(row.id(), row.version(), row.text(), options);
			if (planning != null && !options.isEmpty()) {
				planning.add(query);
			} else if (planning == null && !options.isEmpty()) {
				var verdict = results.get(row.id());
				if (verdict != null && verdict.request().options().containsAll(options)) {
					if (verdict.selected() != null && options.contains(verdict.selected())) {
						match = top.stream().filter(m -> verdict.selected().equals(byGroup.get(m.id()))).findFirst().orElseThrow();
					}
				} else {
					System.out.println("QA_NO_VERDICT");
				}
			}
		}
		repo.store(room, row.id(), match);
	}
}
