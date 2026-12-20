package com.team12.platform.chat.lua;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import org.springframework.context.annotation.Profile;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@Service
@Profile("chat")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class ChatAcceptanceService {

	private static final int MAX_TEXT_CODE_POINTS = 500;
	private static final int NUL = 0;
	private static final Pattern UUID_FORMAT = Pattern
		.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

	private final StringRedisTemplate redis;

	@SuppressWarnings("rawtypes")
	private final RedisScript<List> acceptChatScript;

	private final ChatRateLimitSettings rateLimit;

	public ChatAcceptResult accept(long roomId, long userId, String nickname, String text, String clientMsgId) {
		if (text == null || text.isEmpty() || text.indexOf(NUL) >= 0) {
			return new ChatAcceptResult.Rejected(ChatRejectReason.INVALID_REQUEST);
		}
		if (text.codePointCount(0, text.length()) > MAX_TEXT_CODE_POINTS) {
			return new ChatAcceptResult.Rejected(ChatRejectReason.TOO_LONG);
		}
		if (clientMsgId == null || !UUID_FORMAT.matcher(clientMsgId).matches()) {
			return new ChatAcceptResult.Rejected(ChatRejectReason.INVALID_REQUEST);
		}

		List<String> keys = List.of(ChatKeys.seq(roomId), ChatKeys.chat(roomId), ChatKeys.ended(roomId),
			ChatKeys.rateLimit(roomId, userId));
		List<?> raw;
		try {
			raw = redis.execute(acceptChatScript, keys,
				String.valueOf(userId), nickname, text, clientMsgId.toLowerCase(Locale.ROOT),
				String.valueOf(rateLimit.max()), String.valueOf(rateLimit.window().toSeconds()));
		} catch (RedisConnectionFailureException | QueryTimeoutException e) {
			return new ChatAcceptResult.Rejected(ChatRejectReason.TEMPORARILY_UNAVAILABLE);
		}
		return ChatAcceptResultParser.parse(raw);
	}
}
