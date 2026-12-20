package com.team12.platform.ops;

import java.time.OffsetDateTime;
import java.util.Optional;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * Redis 장애 복구(OPS-02)에서 DB 기준값을 읽는다. 저장된 채팅과 Persister 커서가 복구의 기준이다(SPEC 10.1).
 */
@Repository
@Profile("redis-recovery")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class ChatRecoveryRepository {
	private final JdbcClient jdbc;

	boolean roomExists(long roomId) {
		return jdbc.sql("SELECT EXISTS (SELECT 1 FROM chat_rooms WHERE id = :roomId)")
			.param("roomId", roomId)
			.query(Boolean.class)
			.single();
	}

	/** 저장된 마지막 채팅. 없으면 비어 있다. */
	Optional<StoredTail> findStoredTail(long roomId) {
		return jdbc.sql("""
			SELECT chat_seq, received_at FROM chat_messages
			WHERE chat_room_id = :roomId
			ORDER BY chat_seq DESC
			LIMIT 1
			""")
			.param("roomId", roomId)
			.query(StoredTail.class)
			.optional();
	}

	Optional<Cursor> findCursor(long roomId) {
		return jdbc.sql("SELECT last_stream_id, last_chat_seq FROM room_cursor WHERE chat_room_id = :roomId")
			.param("roomId", roomId)
			.query(Cursor.class)
			.optional();
	}

	record StoredTail(long chatSeq, OffsetDateTime receivedAt) {
	}

	record Cursor(String lastStreamId, long lastChatSeq) {
	}
}
