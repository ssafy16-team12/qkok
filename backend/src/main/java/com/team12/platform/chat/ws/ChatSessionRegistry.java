package com.team12.platform.chat.ws;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.WebSocketSessionDecorator;

import com.team12.platform.common.security.JwtChatConnections;
import com.team12.platform.common.security.JwtPrincipal;
import com.team12.platform.common.security.JwtRevocations;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@RequiredArgsConstructor
class ChatSessionRegistry {
	static final CloseStatus SESSION_EXPIRED = new CloseStatus(4401, "SESSION_EXPIRED");
	static final CloseStatus LOGGED_OUT = new CloseStatus(4401, "LOGGED_OUT");
	private static final int CHECK_BATCH = 512;

	private final JwtChatConnections connections;
	private final JwtRevocations revocations;
	private final Map<String, TrackedSession> sessions = new ConcurrentHashMap<>();
	private final Map<String, JwtPrincipal> pendingRemoval = new ConcurrentHashMap<>();

	@Nullable
	WebSocketSession register(WebSocketSession session) throws IOException {
		if (!(session.getPrincipal() instanceof JwtPrincipal principal)) {
			session.close(CloseStatus.POLICY_VIOLATION);
			return null;
		}
		var tracked = new TrackedSession(session, principal);
		// 등록 직후 도착하는 폐기 통지도 연결을 찾을 수 있어야 한다.
		sessions.put(session.getId(), tracked);
		try {
			if (!connections.register(principal, tracked.connectionId)) {
				tracked.blockAndClose(LOGGED_OUT);
				return null;
			}
		} catch (DataAccessException exception) {
			tracked.blockAndClose(CloseStatus.SERVER_ERROR);
			return null;
		}
		if (sessions.get(session.getId()) != tracked) {
			// Redis 등록을 기다리는 사이 연결 종료 콜백이 먼저 끝난 경우
			removeConnection(tracked.connectionId, principal);
			return null;
		}
		return tracked.blocked ? null : tracked;
	}

	@Nullable
	WebSocketSession active(WebSocketSession session) {
		var tracked = sessions.get(session.getId());
		return tracked == null || !tracked.canExchange() ? null : tracked;
	}

	void unregister(WebSocketSession session) {
		var tracked = sessions.remove(session.getId());
		if (tracked != null) {
			tracked.blocked = true;
			removeConnection(tracked.connectionId, tracked.principal);
		}
	}

	private void removeConnection(String id, JwtPrincipal principal) {
		try {
			connections.unregister(principal, id);
			pendingRemoval.remove(id);
		} catch (DataAccessException exception) {
			pendingRemoval.put(id, principal);
			log.warn("채팅 연결 종료 확인을 재시도합니다.");
		}
	}

	void closeRevoked(String tokenId) {
		for (var session : sessions.values()) {
			if (session.principal.tokenId().equals(tokenId)) {
				session.blockAndClose(LOGGED_OUT);
			}
		}
	}

	void closeExpired(Instant now) {
		for (var session : sessions.values()) {
			if (!now.isBefore(session.principal.expiresAt())) {
				session.blockAndClose(SESSION_EXPIRED);
			} else if (session.blocked) {
				session.blockAndClose(LOGGED_OUT);
			}
		}
	}

	// Pub/Sub 재연결 중 놓친 폐기는 매 메시지 조회 대신 정기 묶음 조회로 복구한다.
	void reconcile(Instant now) {
		closeExpired(now);
		pendingRemoval.entrySet().removeIf(entry -> !now.minusSeconds(30).isBefore(entry.getValue().expiresAt()));
		pendingRemoval.forEach(this::removeConnection);
		List<TrackedSession> current = List.copyOf(sessions.values());
		for (int i = 0; i < current.size(); i += CHECK_BATCH) {
			var batch = current.subList(i, Math.min(i + CHECK_BATCH, current.size()));
			try {
				Set<String> revoked = revocations.revokedTokens(
					batch.stream().map(session -> session.principal.tokenId()).toList());
				for (var session : batch) {
					if (revoked.contains(session.principal.tokenId())) {
						session.blockAndClose(LOGGED_OUT);
					}
				}
			} catch (DataAccessException | IllegalStateException exception) {
				log.warn("JWT 폐기 여부를 확인할 수 없어 채팅 연결을 종료합니다.");
				batch.forEach(session -> session.blockAndClose(CloseStatus.SERVER_ERROR));
			}
		}
	}

	private static final class TrackedSession extends WebSocketSessionDecorator {
		private final String connectionId = UUID.randomUUID().toString();
		private final JwtPrincipal principal;
		private volatile boolean blocked;

		private TrackedSession(WebSocketSession session, JwtPrincipal principal) {
			super(session);
			this.principal = principal;
		}

		@Override
		public void sendMessage(WebSocketMessage<?> message) throws IOException {
			if (canExchange()) {
				super.sendMessage(message);
			}
		}

		private boolean canExchange() {
			return !blocked && Instant.now().isBefore(principal.expiresAt());
		}

		void blockAndClose(CloseStatus status) {
			blocked = true;
			try {
				close(status);
			} catch (IOException | RuntimeException exception) {
				log.warn("차단된 채팅의 연결 종료를 재시도합니다.");
			}
		}
	}
}
