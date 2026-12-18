package com.team12.platform.common.security;

public final class CsrfCookie {
	public static final String NAME = "__Host-qkok-csrf";
	public static final String HEADER = "X-XSRF-TOKEN";

	private CsrfCookie() {
		// REST와 STOMP에서 같은 쿠키·헤더 이름을 사용합니다.
	}
}
