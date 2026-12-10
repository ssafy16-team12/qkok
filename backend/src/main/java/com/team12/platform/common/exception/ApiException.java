package com.team12.platform.common.exception;

import org.springframework.http.HttpStatusCode;
import org.springframework.util.Assert;

public class ApiException extends RuntimeException {
	private final HttpStatusCode status;
	private final String code;

	public ApiException(HttpStatusCode status, String code, String message) {
		super(message);
		Assert.isTrue(status != null && status.isError(), "API 예외에는 HTTP 오류 상태가 필요합니다.");
		Assert.hasText(code, "API 오류 코드가 필요합니다.");
		Assert.hasText(message, "API 오류 안내 문구가 필요합니다.");
		this.status = status;
		this.code = code;
	}

	public HttpStatusCode status() {
		return status;
	}

	public String code() {
		return code;
	}
}
