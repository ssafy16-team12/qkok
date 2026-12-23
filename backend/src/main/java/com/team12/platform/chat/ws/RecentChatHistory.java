package com.team12.platform.chat.ws;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import org.springframework.context.annotation.Profile;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.Limit;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.team12.platform.chat.lua.ChatKeys;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/** 방 구독이 승인된 연결에만 보내는 최근 채팅. 실시간 배치에는 개인 전송 식별자를 넣지 않는다. */
@Repository
@Profile("chat")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class RecentChatHistory {
	static final int LIMIT = 50;
	private final StringRedisTemplate redis;
	private final JdbcClient jdbc;

	Snapshot read(long roomId, long viewerId) {
		// Stream 정리로 비어 있으면 순번 키를 쓴다. 두 읽기 사이에 새 채팅이 오면 그 채팅까지 경계에 넣는다.
		String seq = redis.opsForValue().get(ChatKeys.seq(roomId));
		long boundary = seq == null ? 0 : Long.parseLong(seq);
		List<MapRecord<String, String, String>> records = redis.<String, String>opsForStream()
			.reverseRange(ChatKeys.chat(roomId), Range.unbounded(), Limit.limit().count(LIMIT));
		if (records == null) {
			throw new IllegalStateException("채팅 이력을 읽지 못했습니다.");
		}
		if (!records.isEmpty()) {
			boundary = Math.max(boundary, Long.parseLong(records.getFirst().getValue().get("seq")));
		}
		// PostgreSQL 커서는 Stream을 읽은 뒤에 확인한다. 종료된 행사는 이력을 열지 않는다.
		var progress = jdbc.sql("""
			SELECT coalesce(c.last_chat_seq, 0)
			FROM chat_rooms r LEFT JOIN room_cursor c ON c.chat_room_id = r.id
			WHERE r.id = :room AND r.status = 'LIVE'
			""")
			.param("room", roomId).query(Long.class).optional();
		if (progress.isEmpty()) {
			return new Snapshot(boundary, List.of());
		}
		long saved = progress.get();
		// Stream과 순번 키가 모두 비어 있으면 저장이 끝난 위치까지 복원한다.
		if (boundary == 0) {
			boundary = saved;
		}
		var recent = new ArrayList<Item>(LIMIT);
		for (var record : records) {
			Map<String, String> fields = record.getValue();
			if (Long.parseLong(fields.get("seq")) <= saved) {
				break;
			}
			var chat = ChatItem.from(fields);
			recent.add(new Item(chat.seq(), chat.userId(), chat.nickname(), chat.text(), chat.acceptedAt(),
				chat.userId() == viewerId ? fields.get("clientMsgId") : null));
		}
		// 커서가 지난 순번은 DB만 사용해 삭제되거나 중복 처리된 행을 Redis에서 되살리지 않는다.
		if (saved > 0 && recent.size() < LIMIT) {
			recent.addAll(stored(roomId, viewerId, Math.min(boundary, saved), LIMIT - recent.size()));
		}
		Collections.reverse(recent);
		return new Snapshot(boundary, recent);
	}

	private List<Item> stored(long roomId, long viewerId, long through, int limit) {
		return jdbc.sql("""
			SELECT m.chat_seq, m.user_id, u.nickname, m.content, m.received_at,
				CASE WHEN m.user_id = :viewer THEN m.client_msg_id END AS own_id
			FROM chat_messages m JOIN users u ON u.id = m.user_id
			WHERE m.chat_room_id = :room AND m.chat_seq <= :through AND m.deleted_at IS NULL
			ORDER BY m.chat_seq DESC LIMIT :limit
			""")
			.param("viewer", viewerId).param("room", roomId).param("through", through).param("limit", limit)
			.query((row, index) -> new Item(row.getLong("chat_seq"), row.getLong("user_id"),
				row.getString("nickname"), row.getString("content"),
				row.getTimestamp("received_at").toInstant().toString(), row.getString("own_id")))
			.list();
	}

	record Snapshot(long fromSeq, List<Item> recent) {
	}

	record Item(long seq, long userId, String nickname, String text, String acceptedAt, String ownClientMsgId) {
	}
}
