package com.team12.platform.common.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.oauth2.jwt.BadJwtException;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import jakarta.servlet.http.Cookie;

class JwtAuthenticationTest {
	private static final String ISSUER = "https://qkok.example";
	private static final String AUDIENCE = "qkok";
	private static final String TOKEN_ID = "test-token";
	private static final Instant NOW = Instant.parse("2026-12-09T05:00:00Z");

	private static RSAKey currentKey;
	private static RSAKey previousKey;

	private JwtCookieAuthenticator authenticator;

	@BeforeAll
	static void generateTestKeys() throws JOSEException {
		currentKey = new RSAKeyGenerator(2048).keyID("current").generate();
		previousKey = new RSAKeyGenerator(2048).keyID("previous").generate();
	}

	@BeforeEach
	void setUp() {
		authenticator = authenticatorWithKeys(publicKeys(currentKey));
	}

	@Test
	void providesVerifiedIdentityAndExpiry() throws JOSEException {
		String token = sign(currentKey, validClaims(NOW).build());

		JwtPrincipal principal = authenticator.authenticate(request(accessCookie(token)));

		assertThat(principal.userId()).isEqualTo(42);
		assertThat(principal.getName()).isEqualTo("42");
		assertThat(principal.tokenId()).isEqualTo(TOKEN_ID);
		assertThat(principal.expiresAt()).isEqualTo(NOW.plusSeconds(120));
	}

	@Test
	void rejectsMissingAndDuplicateCookies() throws JOSEException {
		String token = sign(currentKey, validClaims(NOW).build());
		var requestWithoutCookie = request(new Cookie("unrelated", "value"));
		requestWithoutCookie.addHeader("Authorization", "Bearer " + token);
		requestWithoutCookie.setParameter("token", token);

		assertRejected(requestWithoutCookie);
		assertRejected(new MockHttpServletRequest());
		assertRejected(request(accessCookie("")));
		assertRejected(request(accessCookie(token), accessCookie(token)));
	}

	@Test
	void acceptsTwoPublicKeysOnlyWhileBothAreConfigured() throws JOSEException {
		String previousToken = sign(previousKey, validClaims(NOW).build());
		String currentToken = sign(currentKey, validClaims(NOW).build());
		var withBothKeys = authenticatorWithKeys(publicKeys(currentKey, previousKey));

		assertThat(withBothKeys.authenticate(request(accessCookie(previousToken))).userId()).isEqualTo(42);
		assertThat(withBothKeys.authenticate(request(accessCookie(currentToken))).userId()).isEqualTo(42);
		assertRejected(request(accessCookie(previousToken)));
	}

	@Test
	void rejectsWrongSignatureAlgorithmAndKeyId() throws JOSEException {
		var claims = validClaims(NOW).build();

		assertRejected(request(accessCookie(sign(previousKey, claims, JWSAlgorithm.RS256, currentKey.getKeyID()))));
		assertRejected(request(accessCookie(sign(currentKey, claims, JWSAlgorithm.RS512, currentKey.getKeyID()))));
		assertRejected(request(accessCookie(sign(currentKey, claims, JWSAlgorithm.RS256, "unknown"))));
		assertRejected(request(accessCookie(sign(currentKey, claims, JWSAlgorithm.RS256, null))));
		assertRejected(request(accessCookie("malformed")));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("invalidClaims")
	void rejectsInvalidClaims(String reason, Consumer<JWTClaimsSet.Builder> change) throws JOSEException {
		var claims = validClaims(NOW);
		change.accept(claims);

		assertThatThrownBy(() -> authenticator.authenticate(request(accessCookie(sign(currentKey, claims.build())))))
			.as(reason)
			.isInstanceOf(BadJwtException.class)
			.hasMessage("JWT 인증에 실패했습니다.");
	}

	@Test
	void acceptsTokenAtItsIssuedAtSkewBoundary() throws JOSEException {
		var claims = validClaims(NOW).issueTime(Date.from(NOW.plusSeconds(5))).build();

		assertThat(authenticator.authenticate(request(accessCookie(sign(currentKey, claims)))).userId()).isEqualTo(42);
	}

	@Test
	void acceptsTokenAtItsNotBeforeBoundary() throws JOSEException {
		var claims = validClaims(NOW).notBeforeTime(Date.from(NOW)).build();

		assertThat(authenticator.authenticate(request(accessCookie(sign(currentKey, claims)))).userId()).isEqualTo(42);
	}

	@ParameterizedTest
	@ValueSource(strings = {"api", "chat"})
	void webRolesUseTheSameCookieAuthentication(String role,
		@TempDir
		Path testDirectory) throws Exception {
		Path keyFile = Files.writeString(testDirectory.resolve("verification.json"), publicKeys(currentKey));
		String token = sign(currentKey, validClaims(Instant.now()).build());

		contextFor(role)
			.withBean(StringRedisTemplate.class, () -> mock(StringRedisTemplate.class))
			.withPropertyValues(
				"qkok.auth.jwt.enabled=true",
				"qkok.auth.jwt.issuer=" + ISSUER,
				"qkok.auth.jwt.audience=" + AUDIENCE,
				"qkok.auth.jwt.public-keys=" + keyFile.toUri(),
				"qkok.auth.jwt.max-lifetime=10m")
			.run(context -> {
				assertThat(context).hasSingleBean(JwtCookieAuthenticator.class);
				assertThat(context.getBean(JwtVerificationConfiguration.Settings.class).issuedAtSkew())
					.isEqualTo(Duration.ofSeconds(5));
				assertThat(context.getBean(JwtCookieAuthenticator.class)
					.authenticate(request(accessCookie(token))).userId()).isEqualTo(42);
			});
	}

	@Test
	void leavesWorkerAndUnconfiguredWebRoleWithoutAuthenticationBean() {
		contextFor("classifier").withPropertyValues("qkok.auth.jwt.enabled=true")
			.run(context -> assertThat(context).doesNotHaveBean(JwtCookieAuthenticator.class));
		contextFor("api").run(context -> assertThat(context).doesNotHaveBean(JwtCookieAuthenticator.class));
	}

	@ParameterizedTest
	@ValueSource(strings = {"api", "chat"})
	void webRolesRejectRevokedTokensAndCannotAuthenticateWhenRedisIsUnavailable(String role,
		@TempDir
		Path testDirectory) throws Exception {
		Path keyFile = Files.writeString(testDirectory.resolve("verification.json"), publicKeys(currentKey));
		Instant now = Instant.now();
		String invalidToken = sign(previousKey, validClaims(now).build());
		String revokedToken = sign(currentKey, validClaims(now).build());
		String otherToken = sign(currentKey, validClaims(now).jwtID("other-session").build());
		var redis = mock(StringRedisTemplate.class);

		contextFor(role)
			.withBean(StringRedisTemplate.class, () -> redis)
			.withPropertyValues(
				"qkok.auth.jwt.enabled=true",
				"qkok.auth.jwt.issuer=" + ISSUER,
				"qkok.auth.jwt.audience=" + AUDIENCE,
				"qkok.auth.jwt.public-keys=" + keyFile.toUri(),
				"qkok.auth.jwt.max-lifetime=10m")
			.run(context -> {
				assertThat(context).hasSingleBean(JwtRevocations.class);
				var cookieAuth = context.getBean(JwtCookieAuthenticator.class);
				assertThatThrownBy(() -> cookieAuth.authenticate(request(accessCookie(invalidToken))))
					.isInstanceOf(BadJwtException.class);
				verify(redis, never()).hasKey(anyString());

				when(redis.hasKey("auth:jwt:revoked:" + TOKEN_ID)).thenReturn(true);
				assertThatThrownBy(() -> cookieAuth.authenticate(request(accessCookie(revokedToken))))
					.isInstanceOf(BadJwtException.class);
				when(redis.hasKey("auth:jwt:revoked:other-session")).thenReturn(false);
				assertThat(cookieAuth.authenticate(request(accessCookie(otherToken))).userId()).isEqualTo(42);

				when(redis.hasKey("auth:jwt:revoked:other-session"))
					.thenThrow(new RedisConnectionFailureException("테스트용 Redis 연결 장애"));
				assertThatThrownBy(() -> cookieAuth.authenticate(request(accessCookie(otherToken))))
					.isInstanceOf(AuthenticationServiceException.class)
					.hasCauseInstanceOf(RedisConnectionFailureException.class);
			});
	}

	@Test
	void failsStartupWhenEnabledWithoutVerificationSettings() {
		contextFor("chat").withPropertyValues("qkok.auth.jwt.enabled=true")
			.run(context -> assertThat(context).hasFailed());
	}

	@Test
	void rejectsPrivateKeysDuplicateKeyIdsAndEmptyKeySets() {
		String privateSet = new JWKSet(currentKey).toString(false);
		String duplicateIds = new JWKSet(List.of(currentKey.toPublicJWK(), currentKey.toPublicJWK())).toString();

		assertThatThrownBy(() -> authenticatorWithKeys(privateSet)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> authenticatorWithKeys(duplicateIds)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> authenticatorWithKeys(new JWKSet().toString()))
			.isInstanceOf(IllegalArgumentException.class);
	}

	private static Stream<Arguments> invalidClaims() {
		return Stream.of(
			changed("missing issuer", claims -> claims.issuer(null)),
			changed("different issuer", claims -> claims.issuer("https://other.example")),
			changed("missing audience", claims -> claims.audience(List.of())),
			changed("different audience", claims -> claims.audience("another-service")),
			changed("additional audience", claims -> claims.audience(List.of(AUDIENCE, "another-service"))),
			changed("missing user ID", claims -> claims.subject(null)),
			changed("invalid user ID", claims -> claims.subject("042")),
			changed("out-of-range user ID", claims -> claims.subject("9223372036854775808")),
			changed("numeric subject", claims -> claims.claim("sub", 42)),
			changed("missing token ID", claims -> claims.jwtID(null)),
			changed("blank token ID", claims -> claims.jwtID(" ")),
			changed("missing issued-at", claims -> claims.issueTime(null)),
			changed("missing expiry", claims -> claims.expirationTime(null)),
			changed("expired at boundary", claims -> claims.expirationTime(Date.from(NOW))),
			changed("issued-at beyond skew", claims -> claims.issueTime(Date.from(NOW.plusSeconds(6)))),
			changed("not yet valid", claims -> claims.notBeforeTime(Date.from(NOW.plusSeconds(1)))),
			changed("invalid lifetime", claims -> claims.issueTime(Date.from(NOW.plusSeconds(121)))),
			changed("lifetime exceeds policy", claims -> claims.expirationTime(Date.from(NOW.plusSeconds(900)))));
	}

	private static Arguments changed(String reason, Consumer<JWTClaimsSet.Builder> change) {
		return Arguments.of(reason, change);
	}

	private static JwtCookieAuthenticator authenticatorWithKeys(String keySet) {
		var resource = new ByteArrayResource(keySet.getBytes(StandardCharsets.UTF_8));
		var settings = new JwtVerificationConfiguration.Settings(ISSUER, AUDIENCE, resource,
			Duration.ofMinutes(10), Duration.ofSeconds(5));
		return new JwtCookieAuthenticator(new JwtVerifier(
			JwtVerificationConfiguration.decoder(resource), settings, Clock.fixed(NOW, ZoneOffset.UTC)),
			mock(JwtRevocations.class));
	}

	private static String publicKeys(RSAKey... keys) {
		return new JWKSet(Stream.of(keys).<JWK>map(RSAKey::toPublicJWK).toList()).toString();
	}

	private static JWTClaimsSet.Builder validClaims(Instant now) {
		return new JWTClaimsSet.Builder()
			.issuer(ISSUER)
			.audience(AUDIENCE)
			.subject("42")
			.jwtID(TOKEN_ID)
			.issueTime(Date.from(now.minusSeconds(10)))
			.expirationTime(Date.from(now.plusSeconds(120)));
	}

	private static String sign(RSAKey key, JWTClaimsSet claims) throws JOSEException {
		return sign(key, claims, JWSAlgorithm.RS256, key.getKeyID());
	}

	private static String sign(RSAKey key, JWTClaimsSet claims, JWSAlgorithm algorithm, String keyId)
		throws JOSEException {
		var jwt = new SignedJWT(new JWSHeader.Builder(algorithm).keyID(keyId).build(), claims);
		jwt.sign(new RSASSASigner(key));
		return jwt.serialize();
	}

	private static ApplicationContextRunner contextFor(String role) {
		return new ApplicationContextRunner().withUserConfiguration(JwtVerificationConfiguration.class)
			.withPropertyValues("spring.profiles.active=" + role);
	}

	private static MockHttpServletRequest request(Cookie... cookies) {
		var request = new MockHttpServletRequest();
		request.setCookies(cookies);
		return request;
	}

	private static Cookie accessCookie(String token) {
		return new Cookie(JwtCookieAuthenticator.COOKIE_NAME, token);
	}

	private void assertRejected(MockHttpServletRequest request) {
		assertThatThrownBy(() -> authenticator.authenticate(request))
			.isInstanceOf(BadJwtException.class)
			.hasMessage("JWT 인증에 실패했습니다.");
	}
}
