package com.team12.platform.chat.ws;

import com.team12.platform.chat.lua.ChatAcceptResult;
import com.team12.platform.chat.lua.ChatRejectReason;

/**
 * 보낸 연결에만 돌려주는 접수 결과. acceptedAt은 마이크로초를 잃지 않도록 Instant.toString()으로 직접 만든다.
 */
record ChatReply(String type, String clientMsgId, Long seq, String acceptedAt, String reason,
	Integer retryAfterSeconds) {
	static ChatReply of(String clientMsgId, ChatAcceptResult result) {
		return switch (result) {
			case ChatAcceptResult.Accepted accepted -> new ChatReply("CHAT_ACCEPTED", clientMsgId,
				accepted.seq(), accepted.acceptedAt().toString(), null, null);
			case ChatAcceptResult.Rejected rejected -> new ChatReply("CHAT_REJECTED", clientMsgId, null, null,
				rejected.reason().name(), rejected.retryAfterSeconds());
		};
	}

	static ChatReply rejected(String clientMsgId, ChatRejectReason reason) {
		return new ChatReply("CHAT_REJECTED", clientMsgId, null, null, reason.name(), null);
	}
}
