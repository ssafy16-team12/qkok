package com.team12.platform.common.security;

import java.util.List;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@Component
@Profile({"api", "chat"})
@ConditionalOnProperty(prefix = "qkok.auth.jwt", name = "enabled", havingValue = "true")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class JwtChatConnections {
	public static final String LOGOUT_CHANNEL = "auth:jwt:logout";
	private static final RedisScript<Long> REGISTER = RedisScript.of("""
		if redis.call('EXISTS', KEYS[1]) == 1 or tonumber(redis.call('TIME')[1]) >= tonumber(ARGV[2]) then
			return 0
		end
		redis.call('SADD', KEYS[2], ARGV[1])
		-- 만료 직전 로그아웃이 연결 목록의 자연 만료를 종료 확인으로 오인하지 않게 한다.
		redis.call('EXPIREAT', KEYS[2], tonumber(ARGV[2]) + 30)
		return 1
		""", Long.class);
	private final StringRedisTemplate redis;

	// 핸드셰이크와 실제 연결 사이의 폐기도 놓치지 않도록 검사와 등록을 원자적으로 처리한다.
	public boolean register(JwtPrincipal principal, String connectionId) {
		return Long.valueOf(1).equals(redis.execute(REGISTER, List.of(JwtRevocations.key(principal), key(principal)),
			connectionId, Long.toString(principal.expiresAt().getEpochSecond())));
	}

	public void unregister(JwtPrincipal principal, String connectionId) {
		redis.opsForSet().remove(key(principal), connectionId);
	}

	public void requestClosure(JwtPrincipal principal) {
		redis.convertAndSend(LOGOUT_CHANNEL, principal.tokenId());
	}

	public boolean allClosed(JwtPrincipal principal) {
		return Boolean.FALSE.equals(redis.hasKey(key(principal)));
	}

	private static String key(JwtPrincipal principal) {
		return "auth:jwt:connections:" + principal.tokenId();
	}
}
