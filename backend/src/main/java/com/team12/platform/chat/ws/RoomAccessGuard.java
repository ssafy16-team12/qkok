package com.team12.platform.chat.ws;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.MessageHandler;
import org.springframework.messaging.simp.broker.AbstractBrokerMessageHandler;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ExecutorChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;

import com.team12.platform.common.security.JwtPrincipal;
import com.team12.platform.room.service.RoomParticipant;
import com.team12.platform.room.service.RoomQueryService;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class RoomAccessGuard implements ExecutorChannelInterceptor {
	static final String JOINED_ROOMS = "qkok.joinedRooms";
	private static final String PERSONAL_RESULTS = "/user/queue/events";
	private static final Pattern ROOM_TOPIC = Pattern.compile("/topic/events/([1-9][0-9]*)");
	private static final Pattern ROOM_CHAT = Pattern.compile("/app/events/([1-9][0-9]*)/chat");

	private final RoomQueryService rooms;
	private final ChatBroadcaster broadcaster;

	@Override
	public Message<?> preSend(Message<?> message, MessageChannel channel) {
		StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
		if (accessor == null) {
			return message;
		}
		if (accessor.getCommand() == StompCommand.SUBSCRIBE) {
			authorizeSubscribe(accessor);
		} else if (accessor.getCommand() == StompCommand.SEND) {
			authorizeSend(accessor);
		}
		return message;
	}

	private void authorizeSubscribe(StompHeaderAccessor accessor) {
		String destination = accessor.getDestination();
		if (PERSONAL_RESULTS.equals(destination)) {
			return;
		}
		long roomId = roomId(ROOM_TOPIC, destination);
		RoomParticipant participant = rooms.findParticipant(roomId, principal(accessor).userId())
			.orElseThrow(RoomAccessGuard::denied);
		joinedRooms(accessor).put(roomId, participant.nickname());
	}

	/**
	 * 브로커가 구독을 등록한 뒤에야 경계 순번을 정한다. 승인 단계(preSend)에서 정하면 등록 전에 나간 묶음의
	 * {@code seq > fromSeq} 채팅을 새 구독자가 영영 받지 못한다.
	 */
	@Override
	public void afterMessageHandled(Message<?> message, MessageChannel channel, MessageHandler handler,
		Exception failure) {
		if (failure != null || !(handler instanceof AbstractBrokerMessageHandler)) {
			return;
		}
		StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
		if (accessor == null || accessor.getCommand() != StompCommand.SUBSCRIBE
			|| accessor.getDestination() == null || accessor.getUser() == null) {
			return;
		}
		Matcher matcher = ROOM_TOPIC.matcher(accessor.getDestination());
		if (matcher.matches()) {
			broadcaster.join(Long.parseLong(matcher.group(1)), accessor.getSessionId(),
				accessor.getUser().getName());
		}
	}

	private void authorizeSend(StompHeaderAccessor accessor) {
		long roomId = roomId(ROOM_CHAT, accessor.getDestination());
		if (!joinedRooms(accessor).containsKey(roomId)) {
			throw denied();
		}
	}

	private static long roomId(Pattern pattern, String destination) {
		if (destination == null) {
			throw denied();
		}
		Matcher matcher = pattern.matcher(destination);
		if (!matcher.matches()) {
			throw denied();
		}
		try {
			return Long.parseLong(matcher.group(1));
		} catch (NumberFormatException e) {
			throw denied();
		}
	}

	private static JwtPrincipal principal(StompHeaderAccessor accessor) {
		if (accessor.getUser() instanceof JwtPrincipal principal) {
			return principal;
		}
		throw denied();
	}

	@SuppressWarnings("unchecked")
	private static Map<Long, String> joinedRooms(StompHeaderAccessor accessor) {
		Map<String, Object> session = accessor.getSessionAttributes();
		if (session == null) {
			throw denied();
		}
		return (Map<Long, String>)session.computeIfAbsent(JOINED_ROOMS, key -> new ConcurrentHashMap<Long, String>());
	}

	private static MessageDeliveryException denied() {
		return new MessageDeliveryException("이 방을 이용할 권한이 없습니다.");
	}
}
