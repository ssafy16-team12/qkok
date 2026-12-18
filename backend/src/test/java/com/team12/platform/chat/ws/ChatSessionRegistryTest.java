package com.team12.platform.chat.ws;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.time.Instant;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketSession;

import com.team12.platform.common.security.JwtPrincipal;

class ChatSessionRegistryTest {
	private static final Instant NOW = Instant.parse("2026-12-24T10:00:00Z");

	private final ChatSessionRegistry registry = new ChatSessionRegistry();

	@Test
	@DisplayName("만료 시각이 지난 연결만 4401로 닫는다")
	void closesOnlyExpiredSessions() throws IOException {
		WebSocketSession expired = session("expired", NOW);
		WebSocketSession valid = session("valid", NOW.plusSeconds(1));
		registry.register(expired);
		registry.register(valid);

		registry.closeExpired(NOW);

		verify(expired).close(new CloseStatus(4401, "SESSION_EXPIRED"));
		verify(valid, never()).close(any(CloseStatus.class));
	}

	@Test
	@DisplayName("한 연결을 닫다 실패해도 나머지 만료 연결은 닫는다")
	void keepsClosingWhenOneSessionFails() throws IOException {
		WebSocketSession failing = session("failing", NOW.minusSeconds(1));
		WebSocketSession expired = session("expired", NOW.minusSeconds(1));
		doThrow(new IOException("broken")).when(failing).close(any(CloseStatus.class));
		registry.register(failing);
		registry.register(expired);

		registry.closeExpired(NOW);

		verify(expired).close(new CloseStatus(4401, "SESSION_EXPIRED"));
	}

	private WebSocketSession session(String id, Instant expiresAt) {
		WebSocketSession session = mock(WebSocketSession.class);
		when(session.getId()).thenReturn(id);
		when(session.getPrincipal()).thenReturn(new JwtPrincipal(42L, "token-" + id, expiresAt));
		return session;
	}
}
