package com.team12.platform.chat.lua;

import java.time.Instant;
import java.util.List;
import java.util.regex.Pattern;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class ChatAcceptResultParser {

	private static final int RESULT_SIZE = 3;
	private static final Pattern SEQ = Pattern.compile("[1-9][0-9]*");
	private static final Pattern RETRY_AFTER = Pattern.compile("-?[0-9]{1,9}");
	private static final Pattern EPOCH_MICROS = Pattern.compile("[0-9]{16}");
	private static final long MICROS_PER_SECOND = 1_000_000L;
	private static final long NANOS_PER_MICRO = 1_000L;

	static ChatAcceptResult parse(List<?> raw) {
		if (raw == null || raw.size() != RESULT_SIZE) {
			throw violation(raw, null);
		}
		String status = text(raw, 0);
		String second = text(raw, 1);
		String third = text(raw, 2);
		return switch (status) {
			// 재전송(DUP)도 처음 접수 결과를 그대로 돌려준다
			case "OK", "DUP" -> parseAccepted(raw, second, third);
			case "ENDED" -> parseEnded(raw, second, third);
			case "RATE_LIMITED" -> parseRateLimited(raw, second, third);
			case "PAUSED" -> parsePaused(raw, second, third);
			default -> throw violation(raw, null);
		};
	}

	private static ChatAcceptResult parseAccepted(List<?> raw, String seqText, String acceptedAtText) {
		if (!SEQ.matcher(seqText).matches() || !EPOCH_MICROS.matcher(acceptedAtText).matches()) {
			throw violation(raw, null);
		}
		long seq;
		try {
			seq = Long.parseLong(seqText);
		} catch (NumberFormatException e) {
			throw violation(raw, e);
		}
		long micros = Long.parseLong(acceptedAtText);
		Instant acceptedAt = Instant.ofEpochSecond(
			micros / MICROS_PER_SECOND, micros % MICROS_PER_SECOND * NANOS_PER_MICRO);
		return new ChatAcceptResult.Accepted(seq, acceptedAt);
	}

	private static ChatAcceptResult parseRateLimited(List<?> raw, String retryAfterText, String third) {
		if (!third.isEmpty() || !RETRY_AFTER.matcher(retryAfterText).matches()) {
			throw violation(raw, null);
		}
		// TTL이 막 끝나 0이나 -1(만료 없음, 정상 경로에서는 없음)이면 1초 뒤 재시도로 안내한다
		int retryAfter = Math.max(1, Integer.parseInt(retryAfterText));
		return new ChatAcceptResult.Rejected(ChatRejectReason.RATE_LIMITED, retryAfter);
	}

	private static ChatAcceptResult parsePaused(List<?> raw, String second, String third) {
		if (!second.isEmpty() || !third.isEmpty()) {
			throw violation(raw, null);
		}
		return new ChatAcceptResult.Rejected(ChatRejectReason.TEMPORARILY_UNAVAILABLE);
	}

	private static ChatAcceptResult parseEnded(List<?> raw, String second, String third) {
		if (!second.isEmpty() || !third.isEmpty()) {
			throw violation(raw, null);
		}
		return new ChatAcceptResult.Rejected(ChatRejectReason.EVENT_NOT_LIVE);
	}

	private static String text(List<?> raw, int index) {
		if (raw.get(index) instanceof String value) {
			return value;
		}
		throw violation(raw, null);
	}

	private static IllegalStateException violation(List<?> raw, Throwable cause) {
		return new IllegalStateException("Lua 접수 결과 계약 위반: " + raw, cause);
	}
}
