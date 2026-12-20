package com.team12.platform.chat.lua;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ChatKeys {

	public static String seq(long roomId) {
		return "room:{%d}:seq".formatted(roomId);
	}

	public static String chat(long roomId) {
		return "room:{%d}:chat".formatted(roomId);
	}

	public static String rateLimit(long roomId, long userId) {
		return "room:{%d}:ratelimit:%d".formatted(roomId, userId);
	}

	/**
	 * @param clientMsgId 소문자로 정규화한 값
	 */
	public static String dedup(long roomId, long userId, String clientMsgId) {
		return "room:{%d}:dedup:%d:%s".formatted(roomId, userId, clientMsgId);
	}

	public static String ended(long roomId) {
		return "room:{%d}:ended".formatted(roomId);
	}
}
