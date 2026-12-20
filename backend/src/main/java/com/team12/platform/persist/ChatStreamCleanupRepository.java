package com.team12.platform.persist;

import java.util.Collection;
import java.util.List;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * Stream 정리(CHAT-10) 기준이 되는 DB 상태: 행사 상태·종료 경계와 Persister 커서.
 */
@Repository
@Profile("persister")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class ChatStreamCleanupRepository {
	private final JdbcClient jdbc;

	List<RoomState> findStates(Collection<Long> roomIds) {
		if (roomIds.isEmpty()) {
			return List.of();
		}
		return jdbc.sql("""
			SELECT r.id, r.status, r.end_stream_id, coalesce(c.last_stream_id, '0-0') AS cursor
			FROM chat_rooms r
			LEFT JOIN room_cursor c ON c.chat_room_id = r.id
			WHERE r.id IN (:roomIds)
			""")
			.param("roomIds", roomIds)
			.query(RoomState.class)
			.list();
	}

	/**
	 * @param endStreamId 종료 경계. 종료 전이거나 경계 기록 전(V9 이전) 행사는 null
	 * @param cursor Persister가 저장을 마친 마지막 Stream 위치. 저장 전이면 {@code 0-0}
	 */
	record RoomState(long id, String status, String endStreamId, String cursor) {
	}
}
