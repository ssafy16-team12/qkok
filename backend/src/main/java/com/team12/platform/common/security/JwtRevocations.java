package com.team12.platform.common.security;

import java.time.Clock;
import java.util.concurrent.TimeUnit;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.types.Expiration;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public final class JwtRevocations {
	private static final String KEY_PREFIX = "auth:jwt:revoked:";

	private final StringRedisTemplate redis;
	private final Clock clock;

	/** 폐기 기록은 같은 JWT가 다시 제출되어도 원래 만료 시각까지 유지합니다. */
	public void revoke(JwtPrincipal principal) {
		if (principal.expiresAt().isAfter(clock.instant())) {
			var expiration = Expiration.unixTimestamp(principal.expiresAt().getEpochSecond(), TimeUnit.SECONDS);
			if (redis.opsForValue().setIfAbsent(key(principal), "1", expiration) == null) {
				throw new IllegalStateException("JWT 폐기 기록을 확인할 수 없습니다.");
			}
		}
	}

	/** 검증된 JWT의 만료 및 폐기 여부를 확인합니다. 저장소 오류가 나면 인증을 진행하지 않습니다. */
	public void requireActive(JwtPrincipal principal) {
		if (!principal.expiresAt().isAfter(clock.instant())) {
			throw JwtVerifier.invalidToken();
		}
		Boolean revoked = redis.hasKey(key(principal));
		if (revoked == null) {
			throw new IllegalStateException("JWT 폐기 상태를 확인할 수 없습니다.");
		}
		if (revoked) {
			throw JwtVerifier.invalidToken();
		}
	}

	private static String key(JwtPrincipal principal) {
		return KEY_PREFIX + principal.tokenId();
	}
}
