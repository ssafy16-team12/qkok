package com.team12.platform.common.security;

import java.util.Optional;

import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.util.StringUtils;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public final class JwtCookieAuthenticator {
	public static final String COOKIE_NAME = "__Host-qkok-access";

	private final JwtVerifier verifier;
	private final Optional<JwtRevocations> revocations;

	/**
	 * 검증된 신원을 반환합니다. 행사 권한과 CSRF 검증은 각 요청 경로에서 적용합니다.
	 *
	 * @throws BadJwtException 인증 쿠키가 없거나 중복됐거나 JWT가 유효하지 않거나 폐기된 경우
	 */
	public JwtPrincipal authenticate(HttpServletRequest request) {
		Cookie[] cookies = request.getCookies();
		if (cookies == null) {
			throw JwtVerifier.invalidToken();
		}
		Cookie accessCookie = null;
		for (Cookie cookie : cookies) {
			if (COOKIE_NAME.equals(cookie.getName())) {
				if (accessCookie != null) {
					throw JwtVerifier.invalidToken();
				}
				accessCookie = cookie;
			}
		}
		if (accessCookie == null || !StringUtils.hasText(accessCookie.getValue())) {
			throw JwtVerifier.invalidToken();
		}
		JwtPrincipal principal = verifier.verify(accessCookie.getValue());
		revocations.ifPresent(store -> store.requireActive(principal));
		return principal;
	}
}
