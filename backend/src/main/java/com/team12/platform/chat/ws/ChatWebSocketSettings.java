package com.team12.platform.chat.ws;

import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("qkok.chat")
public record ChatWebSocketSettings(List<String> allowedOrigins) {
}
