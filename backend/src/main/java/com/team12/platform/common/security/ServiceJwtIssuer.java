package com.team12.platform.common.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import org.springframework.http.ResponseCookie;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public final class ServiceJwtIssuer {
	private final JwtEncoder encoder;
	private final String issuer;
	private final String audience;
	private final String keyId;
	private final Duration lifetime;
	private final Clock clock;

	public ResponseCookie issueCookie(long userId) {
		Instant issuedAt = clock.instant().truncatedTo(ChronoUnit.SECONDS);
		var header = JwsHeader.with(SignatureAlgorithm.RS256).keyId(keyId).build();
		var claims = JwtClaimsSet.builder()
			.issuer(issuer)
			.audience(List.of(audience))
			.subject(Long.toString(userId))
			.id(UUID.randomUUID().toString())
			.issuedAt(issuedAt)
			.expiresAt(issuedAt.plus(lifetime))
			.build();
		String token = encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
		return ResponseCookie.from(JwtCookieAuthenticator.COOKIE_NAME, token)
			.httpOnly(true)
			.secure(true)
			.sameSite("Lax")
			.path("/")
			.maxAge(lifetime)
			.build();
	}
}
