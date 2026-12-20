package com.team12.platform.chat.ws;

import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;

class SessionTrackingHandler extends WebSocketHandlerDecorator {
	private final ChatSessionRegistry registry;

	SessionTrackingHandler(WebSocketHandler delegate, ChatSessionRegistry registry) {
		super(delegate);
		this.registry = registry;
	}

	@Override
	public void afterConnectionEstablished(WebSocketSession session) throws Exception {
		var tracked = registry.register(session);
		if (tracked != null) {
			super.afterConnectionEstablished(tracked);
		}
	}

	@Override
	public void handleMessage(WebSocketSession session, WebSocketMessage<?> message) throws Exception {
		var active = registry.active(session);
		if (active != null) {
			super.handleMessage(active, message);
		}
	}

	@Override
	public void afterConnectionClosed(WebSocketSession session, CloseStatus closeStatus) throws Exception {
		try {
			super.afterConnectionClosed(session, closeStatus);
		} finally {
			registry.unregister(session);
		}
	}
}
