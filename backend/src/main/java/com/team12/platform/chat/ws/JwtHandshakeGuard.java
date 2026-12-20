package com.team12.platform.chat.ws;

import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

import com.team12.platform.common.security.JwtCookieAuthenticator;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class JwtHandshakeGuard implements HandshakeInterceptor {
	static final String PRINCIPAL_ATTRIBUTE = "qkok.principal";

	private final JwtCookieAuthenticator authenticator;

	@Override
	public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
		WebSocketHandler wsHandler, Map<String, Object> attributes) {
		if (!(request instanceof ServletServerHttpRequest servletRequest)) {
			response.setStatusCode(HttpStatus.UNAUTHORIZED);
			return false;
		}
		try {
			attributes.put(PRINCIPAL_ATTRIBUTE, authenticator.authenticate(servletRequest.getServletRequest()));
			if (!StompCsrfGuard.capture(servletRequest.getServletRequest().getCookies(), attributes)) {
				response.setStatusCode(HttpStatus.FORBIDDEN);
				return false;
			}
			return true;
		} catch (AuthenticationServiceException e) {
			response.setStatusCode(HttpStatus.SERVICE_UNAVAILABLE);
			return false;
		} catch (BadJwtException e) {
			response.setStatusCode(HttpStatus.UNAUTHORIZED);
			return false;
		}
	}

	@Override
	public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
		WebSocketHandler wsHandler, Exception exception) {
		// 핸드셰이크 뒤에는 할 일이 없다
	}
}
