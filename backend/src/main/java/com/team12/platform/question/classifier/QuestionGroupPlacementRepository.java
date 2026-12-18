package com.team12.platform.question.classifier;

import java.util.List;
import java.util.StringJoiner;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@Repository
@Profile("classifier")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class QuestionGroupPlacementRepository {
	private static final double MIN_SIMILARITY = 0.80;
	private static final double MIN_REPRESENTATIVE_SIMILARITY = 0.70;
	private static final double MIN_MARGIN = 0.03;
	private static final String PROFILE = GmsQuestionModels.EMBEDDING_PROFILE;

	private final JdbcClient jdbc;

	@Transactional(propagation = Propagation.MANDATORY)
	void place(long roomId, long questionId, long contentVersion, float[] vector) {
		String embedding = toSqlVector(vector);
		List<GroupMatch> matches = findMatches(roomId, embedding);
		GroupMatch match = acceptableMatch(matches);
		long groupId = match == null ? createGroup(roomId, questionId) : match.id();
		jdbc.sql("""
			UPDATE questions SET group_id = :groupId, embedding = CAST(:embedding AS vector),
				embedding_profile = :profile, embedding_version = :version,
				match_similarity = :similarity, joined_at = clock_timestamp()
			WHERE id = :questionId
			""")
			.param("groupId", groupId).param("embedding", embedding).param("profile", PROFILE)
			.param("version", contentVersion).param("similarity", match == null ? null : match.score())
			.param("questionId", questionId).update();
		jdbc.sql("""
			UPDATE question_groups SET asker_count = (
				SELECT COUNT(DISTINCT user_id) FROM questions
				WHERE group_id = :groupId AND status <> 'EXCLUDED'
			)
			WHERE id = :groupId
			""").param("groupId", groupId).update();
	}

	private List<GroupMatch> findMatches(long roomId, String embedding) {
		return jdbc.sql("""
			WITH best AS (
				SELECT g.id, g.representative_question_id,
					MAX(1 - (q.embedding <=> CAST(:embedding AS vector))) AS score
				FROM question_groups g JOIN questions q ON q.group_id = g.id AND q.chat_room_id = g.chat_room_id
				WHERE g.chat_room_id = :roomId AND g.status IN ('OPEN', 'ANSWERING')
					AND q.stage = 'GROUPED' AND q.status <> 'EXCLUDED' AND q.embedding_profile = :profile
					AND q.embedding_version = q.content_version
				GROUP BY g.id
				ORDER BY score DESC, g.id LIMIT 2
			)
			SELECT best.id, best.score, 1 - (r.embedding <=> CAST(:embedding AS vector)) AS rep_score
			FROM best LEFT JOIN questions r ON r.id = best.representative_question_id
				AND r.group_id = best.id AND r.chat_room_id = :roomId AND r.status <> 'EXCLUDED'
				AND r.embedding_profile = :profile AND r.embedding_version = r.content_version
			ORDER BY best.score DESC, best.id
			""")
			.param("embedding", embedding).param("roomId", roomId).param("profile", PROFILE)
			.query((row, index) -> new GroupMatch(row.getLong("id"), row.getDouble("score"),
				row.getObject("rep_score", Double.class)))
			.list();
	}

	private static GroupMatch acceptableMatch(List<GroupMatch> matches) {
		if (matches.isEmpty()) {
			return null;
		}
		var best = matches.getFirst();
		if (best.score() < MIN_SIMILARITY || best.representativeScore() == null
			|| best.representativeScore() < MIN_REPRESENTATIVE_SIMILARITY
			|| (matches.size() > 1 && best.score() - matches.get(1).score() < MIN_MARGIN)) {
			return null;
		}
		return best;
	}

	private long createGroup(long roomId, long questionId) {
		return jdbc.sql("""
			INSERT INTO question_groups (chat_room_id, representative_text, representative_question_id)
			SELECT q.chat_room_id, m.content, q.id
			FROM questions q JOIN chat_messages m ON m.id = q.chat_message_id
			WHERE q.id = :questionId AND q.chat_room_id = :roomId
			RETURNING id
			""").param("questionId", questionId).param("roomId", roomId).query(Long.class).single();
	}

	private static String toSqlVector(float[] vector) {
		StringJoiner values = new StringJoiner(",", "[", "]");
		for (float value : vector) {
			values.add(Float.toString(value));
		}
		return values.toString();
	}

	private record GroupMatch(long id, double score, Double representativeScore) {
	}
}
