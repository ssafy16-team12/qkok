package com.team12.platform.chat.lua;

import java.time.Instant;

public sealed interface ChatAcceptResult {

	record Accepted(long seq, Instant acceptedAt) implements ChatAcceptResult {
	}

	/**
	 * @param retryAfterSeconds {@code RATE_LIMITED}일 때 다시 보낼 수 있을 때까지 남은 초. 그 밖에는 null
	 */
	record Rejected(ChatRejectReason reason, Integer retryAfterSeconds) implements ChatAcceptResult {
		public Rejected(ChatRejectReason reason) {
			this(reason, null);
		}
	}
}
