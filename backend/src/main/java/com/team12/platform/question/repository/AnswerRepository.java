package com.team12.platform.question.repository;

import java.time.OffsetDateTime;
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
public class AnswerRepository {
	private final JdbcClient jdbc;

	public Optional<Group> lockGroup(long groupId) {
		var room = jdbc.sql("SELECT chat_room_id FROM question_groups WHERE id = :id")
			.param("id", groupId).query(Long.class).optional();
		if (room.isEmpty()) {
			return Optional.empty();
		}
		// 분류 워커와 같은 순서로 행사 잠금을 잡은 뒤 묶음의 소속과 상태를 다시 읽는다.
		jdbc.sql("SELECT pg_advisory_xact_lock(:roomId)")
			.param("roomId", room.get()).query((row, index) -> true).single();
		return jdbc.sql("""
			SELECT r.host_id, r.status AS room_status, g.status AS group_status,
				g.answer_started_at AS started_at, g.answered_at AS ended_at
			FROM question_groups g JOIN chat_rooms r ON r.id = g.chat_room_id
			WHERE g.id = :id AND r.id = :roomId
			FOR SHARE OF r FOR UPDATE OF g
			""")
			.param("id", groupId).param("roomId", room.get())
			.query(Group.class).optional();
	}

	public Answer start(long groupId) {
		return jdbc.sql("""
			UPDATE question_groups SET status = 'ANSWERING', answer_started_at = clock_timestamp()
			WHERE id = :groupId AND status = 'OPEN'
			RETURNING status, answer_started_at AS started_at, answered_at AS ended_at
			""").param("groupId", groupId).query(Answer.class).single();
	}

	public Answer end(long groupId) {
		return jdbc.sql("""
			UPDATE question_groups SET status = 'ANSWERED', answered_at = clock_timestamp()
			WHERE id = :groupId AND status = 'ANSWERING'
			RETURNING status, answer_started_at AS started_at, answered_at AS ended_at
			""").param("groupId", groupId).query(Answer.class).single();
	}

	public void notifyAskers(long groupId) {
		jdbc.sql("""
			INSERT INTO notifications (user_id, event_id, type, ref_id, payload, due_at, push_status)
			SELECT askers.user_id, r.id, 'ANSWER_STARTED', g.id,
				jsonb_build_object('eventId', r.id, 'eventTitle', r.title, 'groupId', g.id,
					'representativeText', g.representative_text), statement_timestamp(), 'PENDING'
			FROM question_groups g JOIN chat_rooms r ON r.id = g.chat_room_id
			JOIN (
				SELECT DISTINCT q.user_id, q.chat_room_id FROM questions q
				JOIN chat_messages m ON m.id = q.chat_message_id AND m.chat_room_id = q.chat_room_id
					AND m.user_id = q.user_id AND m.deleted_at IS NULL
				WHERE q.group_id = :groupId AND q.status <> 'EXCLUDED'
					AND (q.stage = 'GROUPED' OR q.stage IS NULL)
			) askers ON askers.chat_room_id = r.id
			WHERE g.id = :groupId
			""").param("groupId", groupId).update();
	}

	public record Group(long hostId, String roomStatus, String groupStatus, @Nullable OffsetDateTime startedAt,
		@Nullable OffsetDateTime endedAt) {
	}

	public record Answer(String status, OffsetDateTime startedAt, @Nullable OffsetDateTime endedAt) {
	}
}
