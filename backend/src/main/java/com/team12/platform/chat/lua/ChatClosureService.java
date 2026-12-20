package com.team12.platform.chat.lua;

import java.util.List;

import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.team12.platform.common.exception.ApiException;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@Service
@Profile("api")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class ChatClosureService {
	private static final RedisScript<String> END_CHAT = RedisScript.of(new ClassPathResource("lua/end_chat.lua"),
		String.class);
	private final StringRedisTemplate redis;

	public String close(long roomId) {
		try {
			String boundary = redis.execute(END_CHAT, List.of(ChatKeys.chat(roomId), ChatKeys.ended(roomId)));
			if (boundary == null) {
				throw unavailable();
			}
			return boundary;
		} catch (DataAccessException exception) {
			// 응답을 받지 못해도 차단이 이미 적용됐을 수 있다. 같은 종료 요청으로 복구한다.
			throw unavailable();
		}
	}

	private ApiException unavailable() {
		return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "CHAT_CLOSURE_UNAVAILABLE",
			"채팅 접수 종료를 확인하지 못했습니다. 행사 종료를 다시 요청해 주세요.");
	}
}
