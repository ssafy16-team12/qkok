package com.team12.platform.common.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.team12.platform.chat.ws.TestJwt;

@ActiveProfiles("chat")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class JwtRevocationRedisTest {
	private static final TestJwt JWT = TestJwt.create();

	@Autowired
	private StringRedisTemplate redis;

	@DynamicPropertySource
	static void chatSettings(DynamicPropertyRegistry registry) {
		JWT.properties().forEach((name, value) -> registry.add(name, () -> value));
		registry.add("qkok.chat.allowed-origins", () -> "https://qkok.example");
	}

	@Test
	void keepsOnlyTheRevokedTokenBlockedUntilItsOriginalExpiry() {
		var connections = new JwtChatConnections(redis);
		var store = new JwtRevocations(redis, Clock.systemUTC());
		var otherServer = new JwtRevocations(redis, Clock.systemUTC());
		Instant expiresAt = Instant.now().truncatedTo(ChronoUnit.SECONDS).plusSeconds(60);
		String tokenId = UUID.randomUUID().toString();
		var revoked = new JwtPrincipal(42L, tokenId, expiresAt);
		var otherLogin = new JwtPrincipal(42L, UUID.randomUUID().toString(), expiresAt);
		String key = "auth:jwt:revoked:" + tokenId;

		try {
			store.requireActive(revoked);
			assertThat(connections.register(revoked, "before")).isTrue();
			store.revoke(revoked);
			assertThat(connections.register(revoked, "late")).isFalse();
			assertThat(connections.allClosed(revoked)).isFalse();
			assertThat(otherServer.revokedTokens(java.util.List.of(tokenId, otherLogin.tokenId())))
				.containsExactly(tokenId);
			connections.unregister(revoked, "before");
			assertThat(connections.allClosed(revoked)).isTrue();
			assertThatThrownBy(() -> otherServer.requireActive(revoked)).isInstanceOf(BadJwtException.class);
			otherServer.revoke(revoked);
			otherServer.requireActive(otherLogin);
			assertThat(redis.getExpire(key)).isBetween(50L, 60L);
		} finally {
			redis.delete(key);
		}
	}
}
