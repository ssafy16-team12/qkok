package com.team12.platform.chat.ws;

import java.time.Instant;
import java.util.Map;

record ChatItem(long seq, long userId, String nickname, String text, String acceptedAt) {
	private static final int MICROS_DIGITS = 6;
	private static final long NANOS_PER_MICRO = 1_000L;

	static ChatItem from(Map<String, String> fields) {
		// Lua는 acceptedAt을 epoch 마이크로초 문자열로 남긴다
		String micros = fields.get("acceptedAt");
		int split = micros.length() - MICROS_DIGITS;
		Instant acceptedAt = Instant.ofEpochSecond(Long.parseLong(micros.substring(0, split)),
			Long.parseLong(micros.substring(split)) * NANOS_PER_MICRO);
		return new ChatItem(Long.parseLong(fields.get("seq")), Long.parseLong(fields.get("userId")),
			fields.get("nickname"), fields.get("text"), acceptedAt.toString());
	}
}
