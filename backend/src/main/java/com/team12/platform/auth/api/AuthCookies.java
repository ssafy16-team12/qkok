package com.team12.platform.auth.api;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;

import com.team12.platform.common.security.CsrfCookie;
import com.team12.platform.common.security.JwtCookieAuthenticator;

final class AuthCookies {
	private AuthCookies() {
		// 로그아웃과 탈퇴가 같은 방식으로 로그인·CSRF 쿠키를 지웁니다.
	}

	static ResponseEntity<Void> clearedNoContent() {
		return ResponseEntity.noContent().cacheControl(CacheControl.noStore())
			.header(HttpHeaders.SET_COOKIE, clear(JwtCookieAuthenticator.COOKIE_NAME), clear(CsrfCookie.NAME))
			.build();
	}

	private static String clear(String name) {
		return ResponseCookie.from(name, "").secure(true).httpOnly(true).path("/").sameSite("Lax").maxAge(0)
			.build().toString();
	}
}
