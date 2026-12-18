package com.team12.platform.chat.ws;

import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("qkok.chat")
public record ChatWebSocketSettings(List<String> allowedOrigins) {
	public ChatWebSocketSettings {
		if (allowedOrigins == null || allowedOrigins.isEmpty() || allowedOrigins.contains("*")
			|| allowedOrigins.stream().anyMatch(origin -> origin == null || origin.isBlank())) {
			throw new IllegalArgumentException("qkok.chat.allowed-origins에 허용할 출처를 정확히 지정해야 합니다.");
		}
		allowedOrigins = List.copyOf(allowedOrigins);
	}
}
