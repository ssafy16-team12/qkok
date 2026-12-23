package com.team12.platform.chat.ws;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
import org.springframework.messaging.simp.user.UserDestinationMessageHandler;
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
	private static final String SUBSCRIPTION_STATE = "qkok.subscriptionState";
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
		} else if (accessor.getCommand() == StompCommand.UNSUBSCRIBE && accessor.getSessionAttributes() != null) {
			// 해지는 받는 즉시 반영한다. 개인 구독이 없는 동안 등록된 방은 다시 구독될 때까지 기다린다
			subscriptionState(accessor).unsubscribed(accessor.getSubscriptionId());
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
	 * {@code seq > fromSeq} 채팅을 새 구독자가 영영 받지 못한다. 경계 순번은 개인 결과 주소로 가므로 그 구독도
	 * 등록된 뒤에 보낸다. 같은 연결의 두 SUBSCRIBE는 서버에서 병렬로 처리되어 등록 순서가 바뀔 수 있다.
	 */
	@Override
	public void afterMessageHandled(Message<?> message, MessageChannel channel, MessageHandler handler,
		Exception failure) {
		StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
		if (failure != null || accessor == null || accessor.getCommand() != StompCommand.SUBSCRIBE
			|| accessor.getDestination() == null || accessor.getSessionAttributes() == null) {
			return;
		}
		String destination = accessor.getDestination();
		var state = subscriptionState(accessor);
		List<Long> ready = List.of();
		if (PERSONAL_RESULTS.equals(destination) && handler instanceof UserDestinationMessageHandler) {
			ready = state.personalRegistered(accessor.getSubscriptionId());
		} else if (handler instanceof AbstractBrokerMessageHandler) {
			Matcher matcher = ROOM_TOPIC.matcher(destination);
			if (matcher.matches()) {
				ready = state.roomRegistered(Long.parseLong(matcher.group(1)));
			}
		}
		for (long roomId : ready) {
			broadcaster.join(roomId, accessor.getSessionId(), principal(accessor).userId());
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

	private static SubscriptionState subscriptionState(StompHeaderAccessor accessor) {
		return (SubscriptionState)accessor.getSessionAttributes()
			.computeIfAbsent(SUBSCRIPTION_STATE, key -> new SubscriptionState());
	}

	/**
	 * 한 연결에서 브로커에 등록된 구독. 개인 결과 구독 전에 등록된 방은 기다렸다가 함께 경계 순번을 보낸다.
	 */
	static final class SubscriptionState {
		private final Set<String> personalIds = new HashSet<>();
		private final List<Long> waitingRooms = new ArrayList<>();

		synchronized List<Long> personalRegistered(String subscriptionId) {
			personalIds.add(subscriptionId);
			var ready = List.copyOf(waitingRooms);
			waitingRooms.clear();
			return ready;
		}

		synchronized void unsubscribed(String subscriptionId) {
			personalIds.remove(subscriptionId);
		}

		synchronized List<Long> roomRegistered(long roomId) {
			if (!personalIds.isEmpty()) {
				return List.of(roomId);
			}
			waitingRooms.add(roomId);
			return List.of();
		}
	}
}
