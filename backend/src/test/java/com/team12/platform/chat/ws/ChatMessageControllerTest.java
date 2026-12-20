package com.team12.platform.chat.ws;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageSendingOperations;
import org.springframework.messaging.simp.SimpMessageType;

import com.team12.platform.chat.lua.ChatAcceptResult;
import com.team12.platform.chat.lua.ChatAcceptanceService;
import com.team12.platform.chat.lua.ChatRejectReason;
import com.team12.platform.common.security.JwtPrincipal;
import com.team12.platform.room.service.RoomStatus;

class ChatMessageControllerTest {
	private static final JwtPrincipal USER = new JwtPrincipal(42L, "token", Instant.parse("2099-01-01T00:00:00Z"));
	private static final String CLIENT_MSG_ID = "3f2b8c1e-9a4d-4e6f-8b7a-1c2d3e4f5a6b";

	private final RoomStatusCache statuses = mock(RoomStatusCache.class);
	private final ChatAcceptanceService acceptance = mock(ChatAcceptanceService.class);
	private final SimpMessageSendingOperations messaging = mock(SimpMessageSendingOperations.class);
	private final ChatMessageController controller = new ChatMessageController(statuses, acceptance, messaging);

	@Test
	@DisplayName("접수 결과는 보낸 세션의 개인 주소로만 보낸다")
	void repliesOnlyToSendingSession() {
		when(statuses.status(7L)).thenReturn(Optional.of(RoomStatus.LIVE));
		var acceptedAt = Instant.parse("2026-12-20T01:02:03.123456Z");
		when(acceptance.accept(eq(7L), eq(42L), eq("철수"), anyString(), anyString(), eq(false)))
			.thenReturn(new ChatAcceptResult.Accepted(3, acceptedAt));

		controller.send(7L, new ChatSendRequest(CLIENT_MSG_ID, "안녕"), USER, accessor("session-1"));

		verify(messaging).convertAndSend("/queue/events-user" + "session-1",
			new ChatReply("CHAT_ACCEPTED", CLIENT_MSG_ID, 3L, acceptedAt.toString(), null, null));
	}

	@Test
	@DisplayName("시작 전 방이면 접수하지 않고 EVENT_NOT_LIVE를 같은 세션에 보낸다")
	void rejectsScheduledRoom() {
		when(statuses.status(7L)).thenReturn(Optional.of(RoomStatus.SCHEDULED));

		controller.send(7L, new ChatSendRequest(CLIENT_MSG_ID, "안녕"), USER, accessor("session-1"));

		verify(messaging).convertAndSend(eq("/queue/events-user" + "session-1"),
			eq(new ChatReply("CHAT_REJECTED", CLIENT_MSG_ID, null, null, "EVENT_NOT_LIVE", null)));
		verify(acceptance, never()).accept(anyLong(), anyLong(), any(), any(), any(), anyBoolean());
	}

	@Test
	@DisplayName("종료된 방도 Lua로 보내 재전송에는 처음 결과를, 새 채팅에는 거절을 받게 한다")
	void passesEndedRoomToLua() {
		when(statuses.status(7L)).thenReturn(Optional.of(RoomStatus.ENDED));
		when(acceptance.accept(7L, 42L, "철수", "안녕", CLIENT_MSG_ID, true))
			.thenReturn(new ChatAcceptResult.Rejected(ChatRejectReason.EVENT_NOT_LIVE));

		controller.send(7L, new ChatSendRequest(CLIENT_MSG_ID, "안녕"), USER, accessor("session-1"));

		verify(acceptance).accept(7L, 42L, "철수", "안녕", CLIENT_MSG_ID, true);
	}

	@Test
	@DisplayName("방 상태를 조회하지 못해도 이미 접수한 재전송에는 처음 결과를, 새 채팅에는 일시 장애를 보낸다")
	void answersResendWhenStatusLookupFails() {
		when(statuses.status(7L)).thenThrow(new QueryTimeoutException("db"));
		var acceptedAt = Instant.parse("2026-12-20T01:02:03.123456Z");
		when(acceptance.previousResult(7L, 42L, CLIENT_MSG_ID))
			.thenReturn(Optional.of(new ChatAcceptResult.Accepted(3, acceptedAt)));
		String newChat = "4a2b8c1e-9a4d-4e6f-8b7a-1c2d3e4f5a6b";
		when(acceptance.previousResult(7L, 42L, newChat)).thenReturn(Optional.empty());

		controller.send(7L, new ChatSendRequest(CLIENT_MSG_ID, "안녕"), USER, accessor("session-1"));
		controller.send(7L, new ChatSendRequest(newChat, "새 채팅"), USER, accessor("session-1"));

		verify(messaging).convertAndSend("/queue/events-user" + "session-1",
			new ChatReply("CHAT_ACCEPTED", CLIENT_MSG_ID, 3L, acceptedAt.toString(), null, null));
		verify(messaging).convertAndSend("/queue/events-user" + "session-1",
			new ChatReply("CHAT_REJECTED", newChat, null, null, "TEMPORARILY_UNAVAILABLE", null));
		verify(acceptance, never()).accept(anyLong(), anyLong(), any(), any(), any(), anyBoolean());
	}

	private static SimpMessageHeaderAccessor accessor(String sessionId) {
		var accessor = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
		accessor.setSessionId(sessionId);
		Map<String, Object> session = new HashMap<>();
		session.put(RoomAccessGuard.JOINED_ROOMS, new ConcurrentHashMap<>(Map.of(7L, "철수")));
		accessor.setSessionAttributes(session);
		return accessor;
	}
}
