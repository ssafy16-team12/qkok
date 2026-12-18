package com.team12.platform.chat.lua;

import java.time.Instant;

public sealed interface ChatAcceptResult {

	record Accepted(long seq, Instant acceptedAt) implements ChatAcceptResult {
	}

	record Rejected(ChatRejectReason reason) implements ChatAcceptResult {
	}
}
