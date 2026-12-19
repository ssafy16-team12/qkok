package com.team12.platform.persist;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * 방별 저장 위치({@code room_cursor}). 저장 위치는 채팅 저장과 같은 트랜잭션에서만 바꾼다.
 */
@Repository
@Profile("persister")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class RoomCursorRepository {
	static final String START = "0-0";

	private final JdbcClient jdbc;

	/**
	 * Persister가 방을 처음 맡을 때 저장 위치 행을 만든다. 이미 있으면 그대로 둔다.
	 */
	public void ensure(long roomId) {
		jdbc.sql("INSERT INTO room_cursor (chat_room_id) VALUES (:roomId) ON CONFLICT (chat_room_id) DO NOTHING")
			.param("roomId", roomId)
			.update();
	}

	public Optional<String> findLast(long roomId) {
		return jdbc.sql("SELECT last_stream_id FROM room_cursor WHERE chat_room_id = :roomId")
			.param("roomId", roomId)
			.query(String.class)
			.optional();
	}

	public Map<Long, String> findLast(Collection<Long> roomIds) {
		var cursors = new HashMap<Long, String>();
		if (roomIds.isEmpty()) {
			return cursors;
		}
		jdbc.sql("SELECT chat_room_id, last_stream_id FROM room_cursor WHERE chat_room_id IN (:roomIds)")
			.param("roomIds", roomIds)
			.query(rows -> {
				cursors.put(rows.getLong("chat_room_id"), rows.getString("last_stream_id"));
			});
		return cursors;
	}

	/**
	 * 펜싱: 읽기 시작한 위치({@code expected})가 그대로일 때만 전진한다. 다른 Worker가 먼저 커밋했으면 0을 반환한다.
	 * 같은 행을 잠그므로 동시에 처리하는 Worker는 먼저 커밋한 쪽이 끝날 때까지 기다린 뒤 0행을 받는다.
	 *
	 * @param lastChatSeq 이번 묶음에서 처리한 가장 큰 채팅 순번(재전송으로 저장을 건너뛴 순번 포함)
	 */
	public int advance(long roomId, String expected, String next, long lastChatSeq) {
		return jdbc.sql("""
			UPDATE room_cursor
			SET last_stream_id = :next, last_chat_seq = GREATEST(last_chat_seq, :lastChatSeq), updated_at = now()
			WHERE chat_room_id = :roomId AND last_stream_id = :expected
			""")
			.param("roomId", roomId)
			.param("expected", expected)
			.param("next", next)
			.param("lastChatSeq", lastChatSeq)
			.update();
	}
}
