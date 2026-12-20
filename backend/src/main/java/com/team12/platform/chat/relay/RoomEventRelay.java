package com.team12.platform.chat.relay;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.messaging.simp.SimpMessageSendingOperations;

import com.team12.platform.common.realtime.RoomEventPublisher;

import lombok.extern.slf4j.Slf4j;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 방 화면 상태 이벤트 중계(PRIZE-05, SPEC 7.3·8.3). API·Worker가 커밋 뒤 보낸 {@link RoomEventPublisher#CHANNEL} 메시지를 이
 * Chat Server의 {@code /topic/events/{roomId}} 구독자에게 그대로 전달한다. 구독 권한은 STOMP 구독 단계에서 확인한다.
 * 형식이 맞지 않는 메시지는 버리고 경고만 남긴다.
 */
@Slf4j
@Configuration(proxyBeanMethods = false)
@Profile("chat")
class RoomEventRelay {
	static final String TOPIC_PREFIX = "/topic/events/";

	@Bean
	RedisMessageListenerContainer roomEventListenerContainer(RedisConnectionFactory connections,
		SimpMessageSendingOperations messaging, JsonMapper json) {
		var container = new RedisMessageListenerContainer();
		container.setConnectionFactory(connections);
		container.addMessageListener(new Listener(messaging, json), new ChannelTopic(RoomEventPublisher.CHANNEL));
		return container;
	}

	static final class Listener implements MessageListener {
		private final SimpMessageSendingOperations messaging;
		private final JsonMapper json;

		Listener(SimpMessageSendingOperations messaging, JsonMapper json) {
			this.messaging = messaging;
			this.json = json;
		}

		@Override
		public void onMessage(Message message, byte[] pattern) {
			JsonNode root;
			try {
				root = json.readTree(new String(message.getBody(), StandardCharsets.UTF_8));
			} catch (JacksonException ex) {
				log.warn("형식이 맞지 않는 방 화면 이벤트를 버립니다.");
				return;
			}
			JsonNode roomId = root.path("roomId");
			JsonNode event = root.path("event");
			if (!roomId.canConvertToLong() || roomId.asLong() < 1 || !event.isObject()
				|| !event.path("type").isString()) {
				log.warn("형식이 맞지 않는 방 화면 이벤트를 버립니다.");
				return;
			}
			Object body = json.convertValue(event, Map.class);
			messaging.convertAndSend(TOPIC_PREFIX + roomId.asLong(), body);
		}
	}
}
