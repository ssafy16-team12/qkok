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

	private final ChatAcceptSettings settings;

	public ChatAcceptResult accept(long roomId, long userId, String nickname, String text, String clientMsgId) {
		return accept(roomId, userId, nickname, text, clientMsgId, false);
	}

	/**
	 * @param knownEnded DB에서 방이 ENDED임을 확인했으면 true. 재전송이면 처음 결과를 돌려주고, 새 채팅은 Redis ended
	 *     표시가 만료된 뒤에도 거절한다.
	 */
	public ChatAcceptResult accept(long roomId, long userId, String nickname, String text, String clientMsgId,
		boolean knownEnded) {
		if (text == null || text.isEmpty() || text.indexOf(NUL) >= 0) {
			return new ChatAcceptResult.Rejected(ChatRejectReason.INVALID_REQUEST);
		}
		if (text.codePointCount(0, text.length()) > MAX_TEXT_CODE_POINTS) {
			return new ChatAcceptResult.Rejected(ChatRejectReason.TOO_LONG);
		}
		if (clientMsgId == null || !UUID_FORMAT.matcher(clientMsgId).matches()) {
			return new ChatAcceptResult.Rejected(ChatRejectReason.INVALID_REQUEST);
		}

		String normalizedId = clientMsgId.toLowerCase(Locale.ROOT);
		List<String> keys = List.of(ChatKeys.seq(roomId), ChatKeys.chat(roomId), ChatKeys.ended(roomId),
			ChatKeys.rateLimit(roomId, userId), ChatKeys.dedup(roomId, userId, normalizedId));
		List<?> raw;
		try {
			raw = redis.execute(acceptChatScript, keys,
				String.valueOf(userId), nickname, text, normalizedId,
				String.valueOf(settings.rateMax()), String.valueOf(settings.rateWindow().toSeconds()),
				String.valueOf(settings.dedupTtl().toSeconds()), knownEnded ? "1" : "0");
		} catch (RedisConnectionFailureException | QueryTimeoutException e) {
			return new ChatAcceptResult.Rejected(ChatRejectReason.TEMPORARILY_UNAVAILABLE);
		}
		return ChatAcceptResultParser.parse(raw);
	}
}
