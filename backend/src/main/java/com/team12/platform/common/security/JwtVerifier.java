package com.team12.platform.common.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.regex.Pattern;

import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.util.StringUtils;

final class JwtVerifier {
	private static final Pattern USER_ID = Pattern.compile("[1-9][0-9]{0,18}");

	private final JwtDecoder decoder;
	private final JwtVerificationConfiguration.Settings settings;
	private final Clock clock;

	JwtVerifier(JwtDecoder decoder, JwtVerificationConfiguration.Settings settings, Clock clock) {
		this.decoder = decoder;
		this.settings = settings;
		this.clock = clock;
	}

	JwtPrincipal verify(String token) {
		Jwt jwt;
		try {
			jwt = decoder.decode(token);
		} catch (JwtException ex) {
			throw invalidToken();
		}
		if (!settings.issuer().equals(jwt.getClaims().get(JwtClaimNames.ISS))
			|| !List.of(settings.audience()).equals(jwt.getAudience())) {
			throw invalidToken();
		}
		Object subject = jwt.getClaims().get(JwtClaimNames.SUB);
		Object tokenId = jwt.getClaims().get(JwtClaimNames.JTI);
		if (!(subject instanceof String userId) || !USER_ID.matcher(userId).matches()
			|| !(tokenId instanceof String id) || !StringUtils.hasText(id)) {
			throw invalidToken();
		}
		validateTimes(jwt);
		try {
			return new JwtPrincipal(Long.parseLong(userId), id, jwt.getExpiresAt());
		} catch (NumberFormatException ex) {
			throw invalidToken();
		}
	}

	private void validateTimes(Jwt jwt) {
		Instant now = clock.instant();
		Instant issuedAt = jwt.getIssuedAt();
		Instant expiresAt = jwt.getExpiresAt();
		Instant notBefore = jwt.getNotBefore();
		if (issuedAt == null || expiresAt == null || !expiresAt.isAfter(now) || !expiresAt.isAfter(issuedAt)
			|| Duration.between(now, issuedAt).compareTo(settings.issuedAtSkew()) > 0
			|| Duration.between(issuedAt, expiresAt).compareTo(settings.maxLifetime()) > 0
			|| (notBefore != null && notBefore.isAfter(now))) {
			throw invalidToken();
		}
	}

	static BadJwtException invalidToken() {
		return new BadJwtException("JWT 인증에 실패했습니다.");
	}
}
