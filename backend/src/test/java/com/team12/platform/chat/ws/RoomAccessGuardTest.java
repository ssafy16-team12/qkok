package com.team12.platform.chat.ws;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.MessageHandler;
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.simp.user.UserDestinationMessageHandler;
import org.springframework.messaging.support.MessageBuilder;

import com.team12.platform.common.security.JwtPrincipal;
import com.team12.platform.room.service.RoomParticipant;
import com.team12.platform.room.service.RoomQueryService;

class RoomAccessGuardTest {
	private static final JwtPrincipal USER = new JwtPrincipal(42L, "token", Instant.parse("2099-01-01T00:00:00Z"));

	private static final String PERSONAL_SUBSCRIPTION = "sub-personal";

	private final RoomQueryService rooms = mock(RoomQueryService.class);
	private final ChatBroadcaster broadcaster = mock(ChatBroadcaster.class);
	private final RoomAccessGuard guard = new RoomAccessGuard(rooms, broadcaster);
	private final Map<String, Object> session = new HashMap<>();

	@Test
	@DisplayName("입장한 방을 구독하면 통과하고 승인 목록에 방과 닉네임을 남긴다")
	void allowsParticipantSubscription() {
		when(rooms.findParticipant(7L, 42L)).thenReturn(Optional.of(new RoomParticipant("철수")));

		guard.preSend(frame(StompCommand.SUBSCRIBE, "/topic/events/7"), null);

		assertThat(session.get(RoomAccessGuard.JOINED_ROOMS)).isEqualTo(Map.of(7L, "철수"));
		verify(broadcaster, never()).join(anyLong(), any(), anyLong());
	}

	@Test
	@DisplayName("개인 결과 구독이 먼저 등록되어 있으면 방 구독이 브로커에 등록된 뒤에만 경계 순번을 정한다")
	void joinsAfterBrokerRegistersRoomSubscription() {
		registerPersonal();
		var subscribe = frame(StompCommand.SUBSCRIBE, "/topic/events/7");

		guard.afterMessageHandled(subscribe, null, mock(MessageHandler.class), null);
		guard.afterMessageHandled(subscribe, null, mock(SimpleBrokerMessageHandler.class), new RuntimeException());
		verify(broadcaster, never()).join(anyLong(), any(), anyLong());

		guard.afterMessageHandled(subscribe, null, mock(SimpleBrokerMessageHandler.class), null);
		verify(broadcaster).join(eq(7L), any(), eq(42L));
	}

	@Test
	@DisplayName("방 구독이 개인 결과 구독보다 먼저 등록되면 개인 구독이 등록될 때 경계 순번을 정한다")
	void waitsForPersonalSubscriptionBeforeJoining() {
		guard.afterMessageHandled(frame(StompCommand.SUBSCRIBE, "/topic/events/7"), null,
			mock(SimpleBrokerMessageHandler.class), null);
		verify(broadcaster, never()).join(anyLong(), any(), anyLong());

		registerPersonal();

		verify(broadcaster).join(eq(7L), any(), eq(42L));
	}

	@Test
	@DisplayName("개인 결과 구독을 해지한 뒤 등록된 방은 개인 구독이 다시 등록될 때 경계 순번을 정한다")
	void waitsAgainAfterPersonalUnsubscribe() {
		registerPersonal();
		var unsubscribe = StompHeaderAccessor.create(StompCommand.UNSUBSCRIBE);
		unsubscribe.setSubscriptionId(PERSONAL_SUBSCRIPTION);
		unsubscribe.setSessionAttributes(session);
		guard.preSend(MessageBuilder.createMessage(new byte[0], unsubscribe.getMessageHeaders()), null);

		guard.afterMessageHandled(frame(StompCommand.SUBSCRIBE, "/topic/events/7"), null,
			mock(SimpleBrokerMessageHandler.class), null);
		verify(broadcaster, never()).join(anyLong(), any(), anyLong());

		registerPersonal();
		verify(broadcaster).join(eq(7L), any(), eq(42L));
	}

	private void registerPersonal() {
		var subscribe = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
		subscribe.setDestination("/user/queue/events");
		subscribe.setSubscriptionId(PERSONAL_SUBSCRIPTION);
		subscribe.setUser(USER);
		subscribe.setSessionAttributes(session);
		guard.afterMessageHandled(MessageBuilder.createMessage(new byte[0], subscribe.getMessageHeaders()), null,
			mock(UserDestinationMessageHandler.class), null);
	}

	@Test
	@DisplayName("입장하지 않은 방의 구독은 거절한다")
	void rejectsNonParticipantSubscription() {
		when(rooms.findParticipant(7L, 42L)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> guard.preSend(frame(StompCommand.SUBSCRIBE, "/topic/events/7"), null))
			.isInstanceOf(MessageDeliveryException.class);
	}

	@Test
	@DisplayName("개인 결과 주소 구독은 DB를 보지 않고 통과한다")
	void allowsPersonalResultSubscription() {
		guard.preSend(frame(StompCommand.SUBSCRIBE, "/user/queue/events"), null);

		verify(rooms, never()).findParticipant(anyLong(), anyLong());
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = {"/topic/other", "/queue/events", "/user/queue/other", "/topic/events/007",
		"/topic/events/0", "/topic/events/-7", "/topic/events/7/../8", "/topic/events/7/",
		"/topic/events/99999999999999999999"})
	@DisplayName("허용하지 않은 구독 주소와 잘못된 방 번호는 거절한다")
	void rejectsUnknownSubscriptions(String destination) {
		when(rooms.findParticipant(anyLong(), anyLong())).thenReturn(Optional.of(new RoomParticipant("철수")));

		assertThatThrownBy(() -> guard.preSend(frame(StompCommand.SUBSCRIBE, destination), null))
			.isInstanceOf(MessageDeliveryException.class);
	}

	@Test
	@DisplayName("승인한 방으로의 전송은 DB를 보지 않고 통과한다")
	void allowsSendToJoinedRoom() {
		session.put(RoomAccessGuard.JOINED_ROOMS, new HashMap<>(Map.of(7L, "철수")));

		guard.preSend(frame(StompCommand.SEND, "/app/events/7/chat"), null);

		verify(rooms, never()).findParticipant(anyLong(), anyLong());
	}

	@Test
	@DisplayName("다른 방으로의 전송은 거절한다")
	void rejectsSendToOtherRoom() {
		session.put(RoomAccessGuard.JOINED_ROOMS, new HashMap<>(Map.of(7L, "철수")));

		assertThatThrownBy(() -> guard.preSend(frame(StompCommand.SEND, "/app/events/8/chat"), null))
			.isInstanceOf(MessageDeliveryException.class);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = {"/app/other", "/app/events/7/hack", "/app/events/7"})
	@DisplayName("채팅 전송 주소가 아니면 거절한다")
	void rejectsUnknownSend(String destination) {
		session.put(RoomAccessGuard.JOINED_ROOMS, new HashMap<>(Map.of(7L, "철수")));

		assertThatThrownBy(() -> guard.preSend(frame(StompCommand.SEND, destination), null))
			.isInstanceOf(MessageDeliveryException.class);
	}

	private Message<byte[]> frame(StompCommand command, String destination) {
		StompHeaderAccessor accessor = StompHeaderAccessor.create(command);
		accessor.setDestination(destination);
		accessor.setUser(USER);
		accessor.setSessionAttributes(session);
		return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
	}
}
