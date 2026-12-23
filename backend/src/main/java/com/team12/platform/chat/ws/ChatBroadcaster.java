package com.team12.platform.chat.ws;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.context.annotation.Lazy;
import org.springframework.context.annotation.Profile;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.Limit;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.messaging.simp.SimpMessageSendingOperations;
import org.springframework.stereotype.Component;

import com.team12.platform.chat.lua.ChatKeys;

import lombok.extern.slf4j.Slf4j;

/**
 * 이 노드에서 구독 승인한 방의 채팅 Stream을 노드 자신의 커서로 XREAD해 방 구독자에게 묶음으로 보낸다.
 * 구독 승인 때 표시 경계 순번(그때의 {@code room:{r}:seq})을 그 연결에만 알려 주고, 경계까지의 최근 이력과 이후 실시간 배치를 구분한다.
 */
@Slf4j
@Component
@Profile("chat")
class ChatBroadcaster {
	static final int BATCH_LIMIT = 500;
	private static final String EMPTY_STREAM = "0-0";

	private final StringRedisTemplate redis;
	private final SimpMessageSendingOperations messaging;
	private final RecentChatHistory history;
	private final Map<Long, String> cursors = new ConcurrentHashMap<>();

	ChatBroadcaster(StringRedisTemplate redis, RecentChatHistory history,
		@Lazy
		SimpMessageSendingOperations messaging) {
		this.redis = redis;
		this.history = history;
		this.messaging = messaging;
	}

	/**
	 * 방 구독과 개인 결과 구독이 모두 브로커에 등록된 뒤 호출한다. 커서를 경계보다 먼저 잡아야 경계 뒤의 채팅이 빠지지 않는다.
	 * 경계 또는 이력 조회가 실패하면 그 연결에 {@code ROOM_JOIN_FAILED}를 보내 클라이언트가 방 구독을 다시 하게 한다.
	 */
	void join(long roomId, String sessionId, long viewerId) {
		Object event;
		try {
			cursors.computeIfAbsent(roomId, this::latestId);
			var snapshot = history.read(roomId, viewerId);
			event = new RoomJoined("ROOM_JOINED", roomId, snapshot.fromSeq(), snapshot.recent());
		} catch (RuntimeException e) {
			log.warn("방 구독 경계·최근 채팅 조회 실패 roomId={}", roomId, e);
			event = new RoomJoinFailed("ROOM_JOIN_FAILED", roomId);
		}
		messaging.convertAndSend(PersonalDestinations.events(sessionId), event);
	}

	void broadcastOnce() {
		cursors.forEach((roomId, cursor) -> {
			try {
				broadcast(roomId, cursor);
			} catch (RuntimeException e) {
				log.warn("채팅 묶음 전파 실패 roomId={}", roomId, e);
			}
		});
	}

	private void broadcast(long roomId, String cursor) {
		List<MapRecord<String, String, String>> records = redis.<String, String>opsForStream()
			.read(StreamReadOptions.empty().count(BATCH_LIMIT),
				StreamOffset.create(ChatKeys.chat(roomId), ReadOffset.from(cursor)));
		if (records == null || records.isEmpty()) {
			return;
		}
		var items = records.stream().map(record -> ChatItem.from(record.getValue())).toList();
		messaging.convertAndSend("/topic/events/" + roomId, new ChatBatch("CHAT_BATCH", roomId, items));
		cursors.put(roomId, records.getLast().getId().getValue());
	}

	private String latestId(long roomId) {
		List<MapRecord<String, String, String>> last = redis.<String, String>opsForStream()
			.reverseRange(ChatKeys.chat(roomId), Range.unbounded(), Limit.limit().count(1));
		return last == null || last.isEmpty() ? EMPTY_STREAM : last.getFirst().getId().getValue();
	}

	record RoomJoined(String type, long roomId, long fromSeq, List<RecentChatHistory.Item> recent) {
	}

	record RoomJoinFailed(String type, long roomId) {
	}

	record ChatBatch(String type, long roomId, List<ChatItem> items) {
	}
}
