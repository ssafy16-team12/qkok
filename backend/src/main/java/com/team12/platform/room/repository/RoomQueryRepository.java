package com.team12.platform.room.repository;

import java.util.Optional;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@Repository
@Profile({"api", "chat"})
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class RoomQueryRepository {
	private final JdbcClient jdbc;

	public Optional<String> findParticipantNickname(long roomId, long userId) {
		return jdbc.sql("""
			SELECT u.nickname
			FROM chat_room_participants p
			JOIN users u ON p.user_id = u.id
			WHERE p.chat_room_id = :roomId AND p.user_id = :userId
			""")
			.param("roomId", roomId)
			.param("userId", userId)
			.query(String.class)
			.optional();
	}

	public Optional<String> findStatus(long roomId) {
		return jdbc.sql("""
			SELECT status
			FROM chat_rooms
			WHERE id = :roomId
			""")
			.param("roomId", roomId)
			.query(String.class)
			.optional();
	}
}
