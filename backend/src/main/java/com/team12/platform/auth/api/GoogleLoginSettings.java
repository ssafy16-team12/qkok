package com.team12.platform.auth.api;

import java.net.URI;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.Assert;

@ConfigurationProperties("qkok.auth.google")
record GoogleLoginSettings(String clientId, String clientSecret, URI callbackUri) {
	static final String LOGIN_PATH = "/oauth2/authorization/google";
	static final String CALLBACK_PATH = "/login/oauth2/code/google";

	GoogleLoginSettings {
		Assert.hasText(clientId, "Google 클라이언트 ID가 필요합니다.");
		Assert.hasText(clientSecret, "Google 클라이언트 시크릿이 필요합니다.");
		Assert.isTrue(callbackUri != null && "https".equalsIgnoreCase(callbackUri.getScheme())
			&& callbackUri.getHost() != null && callbackUri.getUserInfo() == null
			&& CALLBACK_PATH.equals(callbackUri.getRawPath())
			&& callbackUri.getRawQuery() == null && callbackUri.getRawFragment() == null,
			"Google 콜백은 /login/oauth2/code/google 경로의 절대 HTTPS 주소여야 합니다.");
	}
}
