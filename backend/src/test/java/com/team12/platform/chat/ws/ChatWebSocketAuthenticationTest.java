package com.team12.platform.chat.ws;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import com.team12.platform.common.security.JwtCookieAuthenticator;

@ActiveProfiles("chat")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ChatWebSocketAuthenticationTest {
	private static final String ORIGIN = "https://qkok.example";
	private static final long USER_ID = 42L;
	private static final TestJwt JWT = TestJwt.create();
	private static final int SWITCHING_PROTOCOLS = 101;
	private static final WebSocket.Listener NO_OP_LISTENER = new WebSocket.Listener() {
		// 메시지를 받아도 할 일이 없다
	};

	@LocalServerPort
	private int port;

	@Autowired
	private SimpUserRegistry users;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		JWT.register(registry);
		registry.add("qkok.chat.allowed-origins", () -> ORIGIN);
	}

	@Test
	@DisplayName("정상 쿠키와 허용 출처로 연결하면 JWT의 사용자로 STOMP 연결된다")
	void connectsAsJwtUser() throws Exception {
		var headers = new WebSocketHttpHeaders();
		headers.add(WebSocketHttpHeaders.COOKIE, accessCookie(JWT.valid(USER_ID)));
		headers.setOrigin(ORIGIN);
		var client = new WebSocketStompClient(new StandardWebSocketClient());

		StompSession session = client.connectAsync(endpoint().toString(), headers, new StompSessionHandlerAdapter() {
			// 연결만 확인하므로 받은 프레임은 처리하지 않는다
		})
			.get(5, TimeUnit.SECONDS);

		assertThat(session.isConnected()).isTrue();
		assertThat(users.getUser(String.valueOf(USER_ID))).isNotNull();
		session.disconnect();
	}

	@Test
	@DisplayName("쿠키가 없거나 중복, 변조, 만료면 업그레이드 전에 401")
	void rejectsInvalidCookieWith401() {
		String valid = JWT.valid(USER_ID);

		assertThat(handshakeStatus(null, ORIGIN)).isEqualTo(401);
		assertThat(handshakeStatus(accessCookie(valid) + "; " + accessCookie(valid), ORIGIN)).isEqualTo(401);
		assertThat(handshakeStatus(accessCookie(valid + "x"), ORIGIN)).isEqualTo(401);
		assertThat(handshakeStatus(accessCookie(JWT.expired(USER_ID)), ORIGIN)).isEqualTo(401);
	}

	@Test
	@DisplayName("정상 쿠키여도 Origin이 없거나 허용 목록과 다르면 403")
	void rejectsMissingOrForeignOriginWith403() {
		String cookie = accessCookie(JWT.valid(USER_ID));

		assertThat(handshakeStatus(cookie, null)).isEqualTo(403);
		assertThat(handshakeStatus(cookie, "https://other.example")).isEqualTo(403);
	}

	private int handshakeStatus(String cookieHeader, String origin) {
		WebSocket.Builder builder = HttpClient.newHttpClient().newWebSocketBuilder();
		if (cookieHeader != null) {
			builder.header("Cookie", cookieHeader);
		}
		if (origin != null) {
			builder.header("Origin", origin);
		}
		try {
			builder.buildAsync(endpoint(), NO_OP_LISTENER).join().abort();
			return SWITCHING_PROTOCOLS;
		} catch (CompletionException e) {
			if (e.getCause() instanceof WebSocketHandshakeException handshake) {
				return handshake.getResponse().statusCode();
			}
			throw e;
		}
	}

	private String accessCookie(String token) {
		return JwtCookieAuthenticator.COOKIE_NAME + "=" + token;
	}

	private URI endpoint() {
		return URI.create("ws://127.0.0.1:" + port + "/ws");
	}
}
