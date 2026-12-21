package com.team12.platform.question.classifier;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;

import com.team12.platform.question.classifier.QuestionGroupMatcher.Match;
import com.team12.platform.question.classifier.QuestionRejection.Eligibility;
import com.team12.platform.question.classifier.SemanticReview.Decision;
import com.team12.platform.question.classifier.SemanticReview.Question;

import lombok.RequiredArgsConstructor;

@Repository
@Profile("classifier")
@RequiredArgsConstructor
class SemanticCandidates {
	private final JdbcClient jdbc;

	// 앞 질문의 잠정 편입을 이 조회에서만 합친다. 새 묶음의 임시 번호는 음수이며 DB에 쓰지 않는다.
	Choice choose(Question input, String vector, Map<Long, Long> planned) {
		var rows = jdbc
			.sql(
				"""
					WITH plan AS (
						SELECT * FROM unnest(:questions, :groups) AS p(qid, gid)
					), members AS (
						SELECT q.id, q.content_version, q.chat_message_id, g.id AS gid,
							g.representative_question_id AS rep, 1 - (q.embedding <=> CAST(:vector AS vector)) AS score
						FROM question_groups g JOIN questions q ON q.group_id=g.id AND q.chat_room_id=g.chat_room_id
						WHERE g.chat_room_id=:room AND g.status IN ('OPEN','ANSWERING') AND q.stage='GROUPED'
							AND q.status <> 'EXCLUDED' AND q.embedding_version=q.content_version
							AND q.embedding_profile=:profile
						UNION ALL
						SELECT q.id, q.content_version, q.chat_message_id, p.gid,
							CASE WHEN p.gid<0 THEN -p.gid ELSE g.representative_question_id END,
							1 - (q.embedding <=> CAST(:vector AS vector))
						FROM plan p JOIN questions q ON q.id=p.qid
						LEFT JOIN question_groups g ON g.id=p.gid AND g.chat_room_id=:room
						WHERE q.chat_room_id=:room
					), ranked AS (
						SELECT gid, MAX(score) AS best FROM members GROUP BY gid
						ORDER BY best DESC, gid<0, abs(gid) LIMIT 4
					)
					SELECT r.gid, r.best, q.id, q.content_version, m.content, q.id=q.rep AS representative, q.score
					FROM ranked r JOIN members q ON q.gid=r.gid
					JOIN chat_messages m ON m.id=q.chat_message_id AND m.chat_room_id=:room
					ORDER BY r.best DESC, r.gid<0, abs(r.gid)
					""")
			.param("room", input.roomId()).param("vector", vector)
			.param("profile", GmsEmbeddingProfile.LARGE.getProfileId())
			.param("questions", new SqlArrayValue("bigint", planned.keySet().toArray()))
			.param("groups", new SqlArrayValue("bigint", planned.values().toArray()))
			.query((row, index) -> new Member(row.getLong("gid"), row.getDouble("best"),
				new Question(input.roomId(), row.getLong("id"), row.getLong("content_version"),
					row.getString("content")),
				row.getBoolean("representative"), row.getDouble("score")))
			.list();
		var grouped = new LinkedHashMap<Long, List<Member>>();
		rows.forEach(row -> grouped.computeIfAbsent(row.group(), key -> new ArrayList<>()).add(row));
		var matches = new ArrayList<Match>();
		var options = new LinkedHashMap<Long, Question>();
		var guard = QuestionRejection.of(input.text());
		var reviewOnly = new HashSet<Long>();
		for (var members : grouped.values()) {
			var first = members.getFirst();
			var rep = members.stream().filter(Member::representative).findFirst().orElse(null);
			matches.add(new Match(first.group(), first.best(), rep == null ? null : rep.score(),
				rep == null ? null : rep.question().text()));
			if (matches.size() > 3 || first.best() < 0.35 || rep == null) {
				continue;
			}
			// 대표가 중립적이어도 다른 구성원과 조건이 다르면 자동 편입하지 않는다.
			var eligibility = eligibility(guard, members);
			if (eligibility != Eligibility.BLOCK) {
				options.put(first.group(), rep.question());
			}
			if (eligibility == Eligibility.REVIEW_ONLY) {
				reviewOnly.add(first.group());
			}
		}
		Match rule = QuestionGroupMatcher.choose(input.text(), matches);
		if (rule != null && options.containsKey(rule.id()) && !reviewOnly.contains(rule.id())) {
			return new Choice(rule, Optional.empty(), matches, options);
		}
		var request = options.isEmpty() ? Optional.<SemanticReview>empty()
			: Optional.of(new SemanticReview(input, List.copyOf(options.values())));
		return new Choice(null, request, matches, options);
	}

	private static Eligibility eligibility(QuestionRejection guard, List<Member> members) {
		var result = Eligibility.ALLOW;
		for (var member : members) {
			var current = guard.compare(QuestionRejection.of(member.question().text()));
			if (current == Eligibility.BLOCK) {
				return current;
			}
			if (current == Eligibility.REVIEW_ONLY) {
				result = current;
			}
		}
		return result;
	}

	private record Member(long group, double best, Question question, boolean representative, double score) {
	}

	record Choice(Match rule, Optional<SemanticReview> request, List<Match> matches, Map<Long, Question> options) {
		Match resolve(Decision decision) {
			if (rule != null || request.isEmpty() || decision == null) {
				return rule;
			}
			return decision.selectedFor(request.get()).flatMap(selected -> matches.stream()
				.filter(match -> selected.equals(options.get(match.id()))).findFirst()).orElse(null);
		}
	}
}
