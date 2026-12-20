package com.team12.platform.common.realtime;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.json.JsonMapper;

/**
 * 방 화면 상태 이벤트(SPEC 7.3·8.3)를 Redis Pub/Sub 채널 {@value #CHANNEL}로 보낸다. 각 Chat Server가 이 채널을 구독해
 * 자기 노드의 {@code /topic/events/{id}} 구독자에게 전달한다({@code chat.relay.RoomEventRelay}).
 *
 * <p>DB 변경에 따른 상태는 커밋 뒤에만 보낸다(7.3). 트랜잭션 안에서 호출하면 커밋 뒤로 미루고, 롤백되면 보내지 않는다.
 * Pub/Sub는 그 순간 연결된 구독자에게만 한 번 전달하므로, 놓친 화면은 경품 카드·입장 응답을 다시 읽어 맞춘다.
 * 전송 실패는 원래 작업을 실패시키지 않고 경고만 남긴다.
 *
 * <p>메시지: {@code {"roomId": 1, "event": {"type": "GIVEAWAY_CLOSED", ...}}}
 */
@Slf4j
@Component
@Profile({"api", "persister", "redis-recovery"})
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class RoomEventPublisher {
	public static final String CHANNEL = "qkok:room-events";

	private final StringRedisTemplate redis;
	private final JsonMapper json;

	/**
	 * @param fields 이벤트 본문. {@code type} 뒤에 이 순서로 붙는다.
	 */
	public void publishAfterCommit(long roomId, String type, Map<String, ?> fields) {
		var event = new LinkedHashMap<String, Object>();
		event.put("type", type);
		event.putAll(fields);
		var envelope = new LinkedHashMap<String, Object>();
		envelope.put("roomId", roomId);
		envelope.put("event", event);
		String message = json.writeValueAsString(envelope);
		if (TransactionSynchronizationManager.isSynchronizationActive()) {
			TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
				@Override
				public void afterCommit() {
					send(roomId, type, message);
				}
			});
		} else {
			send(roomId, type, message);
		}
	}

	private void send(long roomId, String type, String message) {
		try {
			redis.convertAndSend(CHANNEL, message);
		} catch (RuntimeException ex) {
			log.warn("방 화면 이벤트를 보내지 못했습니다. 화면은 다시 조회해 맞춥니다. roomId={} type={} error={}", roomId, type,
				ex.getClass().getSimpleName());
		}
	}
}
