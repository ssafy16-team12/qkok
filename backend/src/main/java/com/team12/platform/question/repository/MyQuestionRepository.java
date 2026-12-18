package com.team12.platform.question.repository;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@Repository
@Profile("api")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class MyQuestionRepository {
	private final JdbcClient jdbc;

	public Optional<EventQuestions> findForMember(long eventId, long userId) {
		return jdbc.sql("""
			SELECT p.user_id AS member_id, q.id, msg.content, msg.received_at,
				g.id AS group_id, g.representative_text, g.status AS group_status
			FROM chat_rooms room
			LEFT JOIN chat_room_participants p ON p.chat_room_id = room.id AND p.user_id = :userId
			LEFT JOIN (questions q JOIN chat_messages msg
				ON msg.id = q.chat_message_id AND msg.chat_room_id = q.chat_room_id
				AND msg.user_id = q.user_id AND msg.deleted_at IS NULL
				LEFT JOIN question_groups g ON g.id = q.group_id AND g.chat_room_id = q.chat_room_id)
				ON q.chat_room_id = room.id AND q.user_id = p.user_id AND q.status <> 'EXCLUDED'
				AND ((q.stage IN ('PENDING_EMBED', 'FAILED') AND q.group_id IS NULL)
					OR (q.stage = 'GROUPED' AND g.status IN ('OPEN', 'ANSWERING', 'ANSWERED')))
			WHERE room.id = :eventId
			ORDER BY msg.received_at DESC, q.id DESC
			""")
			.param("eventId", eventId).param("userId", userId)
			.query(rows -> {
				if (!rows.next()) {
					return Optional.empty();
				}
				boolean joined = rows.getObject("member_id") != null;
				var questions = new ArrayList<Item>();
				do {
					long id = rows.getLong("id");
					if (!rows.wasNull()) {
						questions.add(new Item(id, rows.getString("content"), rows.getObject("group_id", Long.class),
							rows.getString("representative_text"), rows.getString("group_status"),
							rows.getObject("received_at", OffsetDateTime.class)));
					}
				} while (rows.next());
				return Optional.of(new EventQuestions(joined, List.copyOf(questions)));
			});
	}

	public record EventQuestions(boolean joined, List<Item> questions) {
	}

	public record Item(long questionId, String text, @Nullable Long groupId, @Nullable String representativeText,
		@Nullable String groupStatus, OffsetDateTime askedAt) {
	}

}
