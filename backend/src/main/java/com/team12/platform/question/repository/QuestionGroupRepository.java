package com.team12.platform.question.repository;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@Repository
@Profile("api")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class QuestionGroupRepository {
	private final JdbcClient jdbc;

	public Optional<EventQuestionGroups> findForHost(long eventId, long userId, List<String> statuses) {
		return jdbc.sql("""
			SELECT room.host_id, qg.id AS group_id, qg.representative_text, qg.asker_count, qg.status,
				(SELECT count(*) FROM questions question
					WHERE question.chat_room_id = room.id AND question.group_id = qg.id
						AND question.status <> 'EXCLUDED') AS question_count
			FROM chat_rooms room
			LEFT JOIN question_groups qg ON qg.chat_room_id = room.id
				AND room.host_id = :userId AND qg.status IN (:statuses)
			WHERE room.id = :eventId
			ORDER BY qg.asker_count DESC, qg.id ASC
			""")
			.param("eventId", eventId)
			.param("userId", userId)
			.param("statuses", statuses)
			.query(rows -> {
				if (!rows.next()) {
					return Optional.empty();
				}
				boolean host = rows.getLong("host_id") == userId;
				var groups = new ArrayList<QuestionGroup>();
				do {
					long groupId = rows.getLong("group_id");
					if (!rows.wasNull()) {
						groups.add(new QuestionGroup(groupId, rows.getString("representative_text"),
							rows.getInt("asker_count"), rows.getString("status"), rows.getLong("question_count")));
					}
				} while (rows.next());
				return Optional.of(new EventQuestionGroups(host, List.copyOf(groups)));
			});
	}

	public record EventQuestionGroups(boolean host, List<QuestionGroup> groups) {
	}

	public record QuestionGroup(long groupId, String representativeText, int askerCount, String status,
		long questionCount) {
	}
}
