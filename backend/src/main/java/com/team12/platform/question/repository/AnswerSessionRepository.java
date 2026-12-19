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
public class AnswerSessionRepository {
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
			SELECT r.host_id, r.status AS room_status, g.status AS group_status
			FROM question_groups g JOIN chat_rooms r ON r.id = g.chat_room_id
			WHERE g.id = :id AND r.id = :roomId
			FOR SHARE OF r FOR UPDATE OF g
			""")
			.param("id", groupId).param("roomId", room.get())
			.query(Group.class).optional();
	}

	public Session start(long groupId) {
		var session = jdbc.sql("""
			INSERT INTO answer_sessions (group_id) VALUES (:groupId)
			RETURNING id, started_at, ended_at
			""").param("groupId", groupId).query(Session.class).single();
		jdbc.sql("""
			UPDATE question_groups SET status = 'ANSWERING', answer_started_at = :startedAt, answered_at = NULL
			WHERE id = :groupId
			""").param("startedAt", session.startedAt()).param("groupId", groupId).update();
		return session;
	}

	public void notifyAskers(long groupId, long sessionId) {
		jdbc.sql("""
			INSERT INTO notifications (user_id, event_id, type, ref_id, answer_session_id, payload, due_at, push_status)
			SELECT askers.user_id, r.id, 'ANSWER_STARTED', g.id, :sessionId,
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
			""").param("groupId", groupId).param("sessionId", sessionId).update();
	}

	public Optional<Session> latest(long groupId) {
		return jdbc.sql("""
			SELECT id, started_at, ended_at FROM answer_sessions
			WHERE group_id = :groupId ORDER BY id DESC LIMIT 1
			""").param("groupId", groupId).query(Session.class).optional();
	}

	public Optional<Session> end(long groupId) {
		var session = jdbc.sql("""
			UPDATE answer_sessions SET ended_at = clock_timestamp()
			WHERE group_id = :groupId AND ended_at IS NULL
			RETURNING id, started_at, ended_at
			""").param("groupId", groupId).query(Session.class).optional();
		session.ifPresent(closed -> jdbc.sql("""
			UPDATE question_groups SET status = 'ANSWERED', answered_at = :endedAt WHERE id = :groupId
			""").param("endedAt", closed.endedAt()).param("groupId", groupId).update());
		return session;
	}

	public record Group(long hostId, String roomStatus, String groupStatus) {
	}

	public record Session(long id, OffsetDateTime startedAt, @Nullable OffsetDateTime endedAt) {
	}
}
