package com.team12.platform.room.repository;

import java.util.Optional;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@Profile("api")
public class RoomRepository {
	private final JdbcClient jdbc;

	RoomRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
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
}
