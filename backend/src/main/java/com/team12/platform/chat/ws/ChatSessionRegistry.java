package com.team12.platform.chat.ws;

import java.io.IOException;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketSession;

import com.team12.platform.common.security.JwtPrincipal;

class ChatSessionRegistry {
	static final CloseStatus SESSION_EXPIRED = new CloseStatus(4401, "SESSION_EXPIRED");

	private final Map<String, WebSocketSession> sessions = new ConcurrentHashMap<>();

	void register(WebSocketSession session) {
		sessions.put(session.getId(), session);
	}

	void unregister(WebSocketSession session) {
		sessions.remove(session.getId());
	}

	void closeExpired(Instant now) {
		for (WebSocketSession session : sessions.values()) {
			if (session.getPrincipal() instanceof JwtPrincipal principal && !now.isBefore(principal.expiresAt())) {
				close(session);
			}
		}
	}

	private void close(WebSocketSession session) {
		try {
			session.close(SESSION_EXPIRED);
		} catch (IOException | RuntimeException e) {
			// 닫기에 실패한 세션은 다음 주기에 다시 시도한다
		}
	}
}
