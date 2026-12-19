package com.team12.platform.question.repository;

import java.time.OffsetDateTime;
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
public class UnassignedQuestionRepository {
	private final JdbcClient jdbc;

	public Optional<EventQuestions> findForHost(long eventId, long userId, List<String> stages) {
		return jdbc.sql("""
			SELECT room.host_id, q.id, q.stage, msg.content, msg.received_at
			FROM chat_rooms room
			LEFT JOIN (questions q JOIN chat_messages msg
				ON msg.id = q.chat_message_id AND msg.chat_room_id = q.chat_room_id
				AND msg.user_id = q.user_id AND msg.deleted_at IS NULL)
				ON room.id = q.chat_room_id AND room.host_id = :userId
				AND q.status <> 'EXCLUDED' AND q.group_id IS NULL AND q.stage IN (:stages)
				AND (q.stage <> 'CANDIDATE' OR q.last_error_code IN ('TRANSIENT', 'RESPONSE_FORMAT'))
			WHERE room.id = :eventId
			ORDER BY msg.received_at DESC, q.id DESC
			""")
			.param("eventId", eventId).param("userId", userId).param("stages", stages)
			.query(rows -> {
				if (!rows.next()) {
					return Optional.empty();
				}
				boolean host = rows.getLong("host_id") == userId;
				var questions = new ArrayList<Item>();
				do {
					long id = rows.getLong("id");
					if (!rows.wasNull()) {
						questions.add(new Item(id, rows.getString("content"), rows.getString("stage"),
							rows.getObject("received_at", OffsetDateTime.class)));
					}
				} while (rows.next());
				return Optional.of(new EventQuestions(host, List.copyOf(questions)));
			});
	}

	public record EventQuestions(boolean host, List<Item> questions) {
	}

	public record Item(long questionId, String text, String stage, OffsetDateTime askedAt) {
	}

}
