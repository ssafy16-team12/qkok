package com.team12.platform.chat.ws;

import java.util.Map;
import java.util.Optional;

import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageSendingOperations;
import org.springframework.stereotype.Controller;

import com.team12.platform.chat.lua.ChatAcceptanceService;
import com.team12.platform.chat.lua.ChatRejectReason;
import com.team12.platform.common.security.JwtPrincipal;
import com.team12.platform.room.service.RoomStatus;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@Controller
@Profile("chat")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class ChatMessageController {
	private final RoomStatusCache statuses;
	private final ChatAcceptanceService acceptance;
	private final SimpMessageSendingOperations messaging;

	/**
	 * 접수 결과는 보낸 연결에만 보낸다. 그 연결이 이미 닫혔으면 버린다.
	 */
	@MessageMapping("/events/{roomId}/chat")
	void send(
		@DestinationVariable
		long roomId, ChatSendRequest request, JwtPrincipal principal,
		SimpMessageHeaderAccessor accessor) {
		messaging.convertAndSend(PersonalDestinations.events(accessor.getSessionId()),
			reply(roomId, request, principal, accessor));
	}

	private ChatReply reply(long roomId, ChatSendRequest request, JwtPrincipal principal,
		SimpMessageHeaderAccessor accessor) {
		Optional<RoomStatus> status;
		try {
			status = statuses.status(roomId);
		} catch (DataAccessException e) {
			// 방 상태를 몰라도 이미 접수한 채팅의 재전송에는 처음 결과를 돌려주고, 새 채팅은 받지 않는다
			return acceptance.previousResult(roomId, principal.userId(), request.clientMsgId())
				.map(previous -> ChatReply.of(request.clientMsgId(), previous))
				.orElseGet(() -> ChatReply.rejected(request.clientMsgId(), ChatRejectReason.TEMPORARILY_UNAVAILABLE));
		}
		if (status.isEmpty() || status.get() == RoomStatus.SCHEDULED) {
			return ChatReply.rejected(request.clientMsgId(), ChatRejectReason.EVENT_NOT_LIVE);
		}
		// 종료된 방도 Lua로 보낸다: 종료 직후 재전송에는 처음 결과를 돌려주고 새 채팅은 거절한다(CHAT-08)
		var result = acceptance.accept(roomId, principal.userId(), nickname(accessor, roomId), request.text(),
			request.clientMsgId(), status.get() == RoomStatus.ENDED);
		return ChatReply.of(request.clientMsgId(), result);
	}

	@SuppressWarnings("unchecked")
	private static String nickname(SimpMessageHeaderAccessor accessor, long roomId) {
		// RoomAccessGuard가 구독 승인한 방만 SEND를 통과시키므로 닉네임은 항상 있다
		var joined = (Map<Long, String>)accessor.getSessionAttributes().get(RoomAccessGuard.JOINED_ROOMS);
		return joined.get(roomId);
	}
}
