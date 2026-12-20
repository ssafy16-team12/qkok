package com.team12.platform.persist;

import java.time.Instant;
import java.util.Map;

/**
 * 채팅 Stream 레코드 하나. 필드 형식은 채팅 접수 Lua(`accept_chat.lua`)를 따른다.
 *
 * @param streamId Redis Stream 레코드 ID
 * @param acceptedAt Redis {@code TIME}으로 정한 접수 시각
 */
public record StreamChat(String streamId, long seq, long userId, String text, String clientMsgId,
	Instant acceptedAt) {
	private static final long MICROS_PER_SECOND = 1_000_000L;

	/**
	 * @throws InvalidChatRecordException 필드가 없거나 형식이 맞지 않으면. 저장하면 안 되는 데이터라 방 처리를 멈춘다.
	 */
	static StreamChat parse(String streamId, Map<String, String> fields) {
		long seq = positiveLong(fields, "seq");
		long userId = positiveLong(fields, "userId");
		String text = required(fields, "text");
		String clientMsgId = required(fields, "clientMsgId");
		long acceptedMicros = positiveLong(fields, "acceptedAt");
		var acceptedAt = Instant.ofEpochSecond(acceptedMicros / MICROS_PER_SECOND,
			(acceptedMicros % MICROS_PER_SECOND) * 1_000);
		return new StreamChat(streamId, seq, userId, text, clientMsgId, acceptedAt);
	}

	private static String required(Map<String, String> fields, String name) {
		String value = fields.get(name);
		if (value == null || value.isEmpty()) {
			throw new InvalidChatRecordException(name);
		}
		return value;
	}

	private static long positiveLong(Map<String, String> fields, String name) {
		try {
			long value = Long.parseLong(required(fields, name));
			if (value > 0) {
				return value;
			}
		} catch (NumberFormatException ignored) {
			// 아래에서 같은 형식 오류로 처리한다.
		}
		throw new InvalidChatRecordException(name);
	}
}
