package com.team12.platform.chat.ws;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.time.Instant;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import com.team12.platform.common.security.JwtChatConnections;
import com.team12.platform.common.security.JwtPrincipal;
import com.team12.platform.common.security.JwtRevocations;

class ChatSessionRegistryTest {
	private static final Instant NOW = Instant.parse("2026-12-24T10:00:00Z");

	private final JwtChatConnections connections = mock(JwtChatConnections.class);
	private final JwtRevocations revocations = mock(JwtRevocations.class);
	private final ChatSessionRegistry registry = new ChatSessionRegistry(connections, revocations);

	@BeforeEach
	void allowRegistration() {
		when(connections.register(any(), any())).thenReturn(true);
	}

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

	@Test
	void closesRevokedSessionEvenWhenPubSubMessageWasLost() throws IOException {
		var first = session("a", Instant.MAX);
		var other = session("b", Instant.MAX);
		var tracked = registry.register(first);
		registry.register(other);
		when(revocations.revokedTokens(any())).thenReturn(Set.of("token-a"));
		registry.reconcile(NOW);
		verify(first).close(ChatSessionRegistry.LOGGED_OUT);
		verify(other, never()).close(any());
		assertThat(registry.active(first)).isNull();
		assertThat(registry.active(other)).isNotNull();
		tracked.sendMessage(new TextMessage("blocked"));
		verify(first, never()).sendMessage(any());
	}

	@Test
	void retriesCloseAndRemovalWithoutAcknowledgingEarly() throws IOException {
		var tab = session("a", Instant.MAX);
		registry.register(tab);
		doThrow(new IOException()).doNothing().when(tab).close(any());
		registry.closeRevoked("token-a");
		assertThat(registry.active(tab)).isNull();
		registry.reconcile(NOW);
		verify(tab, times(2)).close(ChatSessionRegistry.LOGGED_OUT);
		verify(connections, never()).unregister(any(), any());
		doThrow(new RedisConnectionFailureException("offline")).doNothing()
			.when(connections).unregister(any(), any());
		registry.unregister(tab);
		registry.reconcile(NOW);
		verify(connections, times(2)).unregister(any(), any());
	}

	@Test
	void rejectsConnectionRevokedAfterHandshake() throws IOException {
		var tab = session("a", Instant.MAX);
		when(connections.register(any(), any())).thenReturn(false);
		assertThat(registry.register(tab)).isNull();
		verify(tab).close(ChatSessionRegistry.LOGGED_OUT);
		assertThat(registry.active(tab)).isNull();
	}

	@Test
	void closesExistingSessionsWhenRedisCannotVerifyRevocations() throws IOException {
		var tab = session("a", Instant.MAX);
		registry.register(tab);
		when(revocations.revokedTokens(any())).thenThrow(new RedisConnectionFailureException("offline"));
		registry.reconcile(NOW);
		verify(tab).close(CloseStatus.SERVER_ERROR);
		assertThat(registry.active(tab)).isNull();
	}

	private WebSocketSession session(String id, Instant expiresAt) {
		WebSocketSession session = mock(WebSocketSession.class);
		when(session.getId()).thenReturn(id);
		when(session.getPrincipal()).thenReturn(new JwtPrincipal(42L, "token-" + id, expiresAt));
		return session;
	}
}
