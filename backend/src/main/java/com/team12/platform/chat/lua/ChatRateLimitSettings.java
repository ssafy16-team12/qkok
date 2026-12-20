package com.team12.platform.chat.lua;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 사용자별 방 채팅 도배 제한(고정 창). 초기값 5건 / 5초(SPEC 18장 chat.rateLimit).
 */
@ConfigurationProperties("qkok.chat.rate-limit")
public record ChatRateLimitSettings(Integer max, Duration window) {
	public ChatRateLimitSettings {
		max = max == null ? 5 : max;
		window = window == null ? Duration.ofSeconds(5) : window;
		if (max < 1 || window.toMillis() < 1) {
			throw new IllegalArgumentException("qkok.chat.rate-limit은 1건 이상, 1밀리초 이상이어야 합니다.");
		}
	}
}
