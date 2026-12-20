package com.team12.platform.chat.ws;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;

import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;

import com.team12.platform.common.security.CsrfCookie;

import jakarta.servlet.http.Cookie;

class StompCsrfGuard implements ChannelInterceptor {
	private static final String TOKEN = "qkok.csrf";
	private static final String VERIFIED = "qkok.csrf.verified";

	static boolean capture(Cookie[] cookies, Map<String, Object> session) {
		if (cookies == null) {
			return false;
		}
		String token = null;
		for (var cookie : cookies) {
			if (CsrfCookie.NAME.equals(cookie.getName())) {
				if (token != null || cookie.getValue() == null || cookie.getValue().isBlank()) {
					return false;
				}
				token = cookie.getValue();
			}
		}
		if (token == null) {
			return false;
		}
		session.put(TOKEN, token.getBytes(StandardCharsets.UTF_8));
		return true;
	}

	@Override
	public Message<?> preSend(Message<?> message, MessageChannel channel) {
		var headers = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
		if (headers == null || headers.getCommand() == StompCommand.DISCONNECT) {
			return message;
		}
		var session = headers.getSessionAttributes();
		if (session == null) {
			throw denied();
		}
		var command = headers.getCommand();
		if (command == StompCommand.CONNECT || command == StompCommand.STOMP) {
			var values = headers.getNativeHeader(CsrfCookie.HEADER);
			if (headers.isMutable()) {
				headers.removeNativeHeader(CsrfCookie.HEADER);
			}
			if (!(session.remove(TOKEN) instanceof byte[] expected) || values == null || values.size() != 1
				|| !MessageDigest.isEqual(expected, values.getFirst().getBytes(StandardCharsets.UTF_8))) {
				throw denied();
			}
			session.put(VERIFIED, true);
		}
		// CONNECT를 생략하고 바로 전송·구독하는 경우도 차단한다.
		if (!Boolean.TRUE.equals(session.get(VERIFIED))) {
			throw denied();
		}
		return message;
	}

	private static MessageDeliveryException denied() {
		return new MessageDeliveryException("채팅 연결을 확인해 주세요.");
	}
}
