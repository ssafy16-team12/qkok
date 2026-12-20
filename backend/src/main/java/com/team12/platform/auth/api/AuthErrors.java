package com.team12.platform.auth.api;

import org.springframework.http.HttpStatus;

import com.team12.platform.common.exception.ApiException;

final class AuthErrors {
	private AuthErrors() {
		// REST 인증 오류를 같은 형식으로 생성합니다.
	}

	static ApiException unauthenticated() {
		return new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "로그인이 필요합니다.");
	}

	static ApiException unavailable() {
		return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "AUTH_UNAVAILABLE",
			"인증 상태를 확인할 수 없습니다. 잠시 후 다시 시도해 주세요.");
	}

	static ApiException forbidden() {
		return new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "요청을 처리할 권한이 없습니다.");
	}
}
