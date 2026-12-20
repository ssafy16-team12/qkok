package com.team12.platform.room.repository;

import java.time.OffsetDateTime;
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
public class RoomRepository {
	private static final String ROOM_DETAILS = """
		SELECT id, title, status, host_id
		FROM chat_rooms
		WHERE id = :roomId
		""";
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

	public Optional<RoomEndState> lockForEnd(long roomId) {
		return jdbc.sql("""
			SELECT host_id, status, ended_at FROM chat_rooms
			WHERE id = :roomId FOR NO KEY UPDATE
			""").param("roomId", roomId).query(RoomEndState.class).optional();
	}

	public OffsetDateTime markEnded(long roomId, String boundary) {
		return jdbc.sql("""
			UPDATE chat_rooms SET status = 'ENDED', ended_at = clock_timestamp(), end_stream_id = :boundary
			WHERE id = :roomId AND status = 'LIVE'
			RETURNING ended_at
			""").param("roomId", roomId).param("boundary", boundary).query(OffsetDateTime.class).single();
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

	public Optional<RoomDetails> findDetails(long roomId) {
		return jdbc.sql(ROOM_DETAILS)
			.param("roomId", roomId)
			.query(RoomDetails.class)
			.optional();
	}

	public Optional<RoomDetails> lockForParticipation(long roomId) {
		return jdbc.sql(ROOM_DETAILS + " FOR SHARE")
			.param("roomId", roomId)
			.query(RoomDetails.class)
			.optional();
	}

	public boolean hasParticipant(long roomId, long userId) {
		return jdbc.sql("""
			SELECT EXISTS (
				SELECT 1 FROM chat_room_participants WHERE chat_room_id = :roomId AND user_id = :userId
			)
			""")
			.param("roomId", roomId)
			.param("userId", userId)
			.query(Boolean.class)
			.single();
	}

	public void insertParticipantIfAbsent(long roomId, long userId) {
		jdbc.sql("""
			INSERT INTO chat_room_participants (chat_room_id, user_id)
			VALUES (:roomId, :userId)
			ON CONFLICT (chat_room_id, user_id) DO NOTHING
			""")
			.param("roomId", roomId)
			.param("userId", userId)
			.update();
	}

	public List<ActiveGiveaway> findActiveGiveaways(long roomId) {
		return jdbc.sql("""
			SELECT g.id, g.type, g.prize_name, g.capacity, g.winner_count, g.status, g.opens_at,
				CASE WHEN g.type = 'FIRST_COME' AND g.status = 'OPEN'
					THEN LEAST(g.capacity, g.winner_count + (
						SELECT count(*) FROM coupons c
						WHERE c.giveaway_id = g.id AND c.status = 'AVAILABLE'
							AND (c.expires_at IS NULL OR c.expires_at > statement_timestamp())
					))::integer
					ELSE g.capacity END AS effective_capacity
			FROM giveaways g
			WHERE g.chat_room_id = :roomId AND g.status IN ('SCHEDULED', 'OPEN')
			ORDER BY g.id
			""").param("roomId", roomId).query(ActiveGiveaway.class).list();
	}

	public record ActiveGiveaway(long id, String type, String prizeName, int capacity, int effectiveCapacity,
		int winnerCount, String status, OffsetDateTime opensAt) {
	}

	public record RoomDetails(long id, String title, String status, long hostId) {
	}

	public record RoomSummary(long id, String title, String status) {
	}

	public record RoomEndState(long hostId, String status, OffsetDateTime endedAt) {
	}

	public record RoomStartState(long id, long hostId, String status, OffsetDateTime startedAt) {
	}
}
