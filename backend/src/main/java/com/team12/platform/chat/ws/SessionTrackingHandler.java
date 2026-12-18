package com.team12.platform.chat.ws;

import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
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
		registry.register(session);
		super.afterConnectionEstablished(session);
	}

	@Override
	public void afterConnectionClosed(WebSocketSession session, CloseStatus closeStatus) throws Exception {
		registry.unregister(session);
		super.afterConnectionClosed(session, closeStatus);
	}
}
