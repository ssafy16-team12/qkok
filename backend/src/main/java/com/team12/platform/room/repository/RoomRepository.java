package com.team12.platform.room.repository;

import java.time.OffsetDateTime;
import java.util.Optional;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@Repository
@Profile("api")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class RoomRepository {
	private final JdbcClient jdbc;

	public Optional<RoomSummary> findByJoinCode(String joinCode) {
		return jdbc.sql("""
			SELECT id, title, status
			FROM chat_rooms
			WHERE join_code = :joinCode
			""")
			.param("joinCode", joinCode)
			.query(RoomSummary.class)
			.optional();
	}

	public Optional<RoomStartState> lockForStart(long roomId) {
		return jdbc.sql("""
			SELECT id, host_id, status, started_at
			FROM chat_rooms
			WHERE id = :roomId
			FOR NO KEY UPDATE
			""")
			.param("roomId", roomId)
			.query(RoomStartState.class)
			.optional();
	}

	public OffsetDateTime markStarted(long roomId) {
		return jdbc.sql("""
			UPDATE chat_rooms
			SET status = 'LIVE', started_at = clock_timestamp()
			WHERE id = :roomId AND status = 'SCHEDULED'
			RETURNING started_at
			""")
			.param("roomId", roomId)
			.query(OffsetDateTime.class)
			.single();
	}

	public Optional<Long> insertRoom(long hostId, String title, String joinCode) {
		return jdbc.sql("""
			INSERT INTO chat_rooms (host_id, title, join_code)
			VALUES (:hostId, :title, :joinCode)
			ON CONFLICT (join_code) DO NOTHING
			RETURNING id
			""")
			.param("hostId", hostId)
			.param("title", title)
			.param("joinCode", joinCode)
			.query(Long.class)
			.optional();
	}

	public void insertHostParticipation(long roomId, long hostId) {
		jdbc.sql("""
			INSERT INTO chat_room_participants (chat_room_id, user_id)
			VALUES (:roomId, :hostId)
			""")
			.param("roomId", roomId)
			.param("hostId", hostId)
			.update();
	}

	public record RoomSummary(long id, String title, String status) {
	}

	public record RoomStartState(long id, long hostId, String status, OffsetDateTime startedAt) {
	}
}
