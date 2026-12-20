package com.team12.platform.chat.ws;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import com.team12.platform.common.security.CsrfCookie;
import com.team12.platform.common.security.JwtChatConnections;
import com.team12.platform.common.security.JwtCookieAuthenticator;
import com.team12.platform.common.security.JwtRevocations;

@ActiveProfiles("chat")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ChatWebSocketAuthenticationTest {
	@MockitoBean
	private JwtChatConnections connections;

	@MockitoBean
	private JwtRevocations revocations;

	@BeforeEach
	void allowConnections() {
		when(connections.register(any(), any())).thenReturn(true);
	}

	private static final String ORIGIN = "https://qkok.example";
	private static final long USER_ID = 42L;
	private static final TestJwt JWT = TestJwt.create();
	private static final String CSRF = "test-csrf-value";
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
		registry.add("qkok.chat.logout-listener-enabled", () -> false);
		registry.add("qkok.chat.allowed-origins", () -> ORIGIN);
	}

	@Test
	void requiresExactlyOneCsrfCookieAfterJwtVerification() {
		String access = JwtCookieAuthenticator.COOKIE_NAME + "=" + JWT.valid(USER_ID);
		assertThat(handshakeStatus(access, ORIGIN)).isEqualTo(403);
		assertThat(handshakeStatus(access + "; " + CsrfCookie.NAME + "=", ORIGIN)).isEqualTo(403);
		String cookie = "; " + CsrfCookie.NAME + "=" + CSRF;
		assertThat(handshakeStatus(access + cookie + cookie, ORIGIN)).isEqualTo(403);
	}

	@ParameterizedTest
	@ValueSource(strings = {
		"CONNECT\naccept-version:1.2\nhost:qkok",
		"CONNECT\naccept-version:1.2\nhost:qkok\nX-XSRF-TOKEN:wrong",
		"STOMP\naccept-version:1.2\nhost:qkok\nX-XSRF-TOKEN:wrong",
		"CONNECT\naccept-version:1.2\nhost:qkok\nX-XSRF-TOKEN:test-csrf-value\nX-XSRF-TOKEN:test-csrf-value",
		"SUBSCRIBE\nid:1\ndestination:/topic/events/7",
		"SEND\ndestination:/app/events/7/chat"
	})
	void rejectsInvalidStompFramesBeforeSubscription(String frame) throws Exception {
		var reply = new CompletableFuture<String>();
		var listener = new WebSocket.Listener() {
			@Override
			public CompletionStage<?> onText(WebSocket socket, CharSequence text, boolean last) {
				reply.complete(text.toString());
				return null;
			}
		};
		try (var http = HttpClient.newHttpClient()) {
			var socket = http.newWebSocketBuilder().header("Cookie", accessCookie(JWT.valid(USER_ID)))
				.header("Origin", ORIGIN).buildAsync(endpoint(), listener).get(5, TimeUnit.SECONDS);
			try {
				socket.sendText(frame + "\n\n\0", true).join();
				assertThat(reply.get(5, TimeUnit.SECONDS)).startsWith("ERROR").doesNotContain(CSRF, "wrong");
			} finally {
				socket.abort();
			}
		}
	}

	@Test
	@DisplayName("정상 쿠키와 허용 출처로 연결하면 JWT의 사용자로 STOMP 연결된다")
	void connectsAsJwtUser() throws Exception {
		var client = new WebSocketStompClient(new StandardWebSocketClient());
		try {
			StompSession session = connect(client, new StompHeaders(), new CompletableFuture<>());

			assertThat(session.isConnected()).isTrue();
			assertThat(users.getUser(String.valueOf(USER_ID))).isNotNull();
		} finally {
			client.stop();
		}
	}

	@Test
	@DisplayName("클라이언트가 하트비트를 요청하면 서버도 10초 하트비트로 응답한다")
	void agreesToTenSecondHeartbeat() throws Exception {
		var client = new WebSocketStompClient(new StandardWebSocketClient());
		var clientScheduler = new ThreadPoolTaskScheduler();
		clientScheduler.initialize();
		client.setTaskScheduler(clientScheduler);
		var connectHeaders = new StompHeaders();
		connectHeaders.setHeartbeat(new long[] {10_000, 10_000});
		var connected = new CompletableFuture<StompHeaders>();
		try {
			connect(client, connectHeaders, connected);

			assertThat(connected.get(5, TimeUnit.SECONDS).getHeartbeat()).containsExactly(10_000, 10_000);
		} finally {
			client.stop();
			clientScheduler.shutdown();
		}
	}

	@Test
	@DisplayName("클라이언트가 방송 주소로 직접 보내면 ERROR를 받는다")
	void rejectsClientSendToBrokerDestination() throws Exception {
		var client = new WebSocketStompClient(new StandardWebSocketClient());
		var error = new CompletableFuture<String>();
		try {
			StompSession session = connect(client, new StompHeaders(), new CompletableFuture<>(), error);

			session.send("/topic/events/7", "fake".getBytes(StandardCharsets.UTF_8));

			assertThat(error.get(5, TimeUnit.SECONDS)).isNotNull();
		} finally {
			client.stop();
		}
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
	@DisplayName("폐기 상태를 확인할 수 없으면 연결을 등록하지 않고 업그레이드 전에 503")
	void refusesUpgradeWhenRevocationLookupFails() {
		doThrow(new RedisConnectionFailureException("offline")).when(revocations).requireActive(any());

		assertThat(handshakeStatus(accessCookie(JWT.valid(USER_ID)), ORIGIN)).isEqualTo(503);
		verify(connections, never()).register(any(), any());
	}

	@Test
	@DisplayName("정상 쿠키여도 Origin이 없거나 허용 목록과 다르면 403")
	void rejectsMissingOrForeignOriginWith403() {
		String cookie = accessCookie(JWT.valid(USER_ID));

		assertThat(handshakeStatus(cookie, null)).isEqualTo(403);
		assertThat(handshakeStatus(cookie, "https://other.example")).isEqualTo(403);
	}

	@Test
	@DisplayName("연결 뒤 JWT가 만료되면 서버가 종료 코드 4401로 끊는다")
	void closesExpiredConnectionWith4401() throws Exception {
		HttpClient httpClient = HttpClient.newHttpClient();
		Instant now = Instant.now();
		String shortLived = JWT.sign(USER_ID, now.minusSeconds(1), now.plusSeconds(8));
		var closeCode = new CompletableFuture<Integer>();
		WebSocket.Listener listener = new WebSocket.Listener() {
			@Override
			public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
				closeCode.complete(statusCode);
				return null;
			}

			@Override
			public void onError(WebSocket webSocket, Throwable error) {
				closeCode.completeExceptionally(error);
			}
		};

		WebSocket socket = httpClient.newWebSocketBuilder()
			.header("Cookie", accessCookie(shortLived))
			.header("Origin", ORIGIN)
			.buildAsync(endpoint(), listener)
			.get(5, TimeUnit.SECONDS);
		try {
			assertThat(closeCode.get(15, TimeUnit.SECONDS)).isEqualTo(4401);
		} finally {
			socket.abort();
		}
	}

	private StompSession connect(WebSocketStompClient client, StompHeaders connectHeaders,
		CompletableFuture<StompHeaders> connected) throws Exception {
		return connect(client, connectHeaders, connected, new CompletableFuture<>());
	}

	private StompSession connect(WebSocketStompClient client, StompHeaders connectHeaders,
		CompletableFuture<StompHeaders> connected, CompletableFuture<String> error) throws Exception {
		var headers = new WebSocketHttpHeaders();
		headers.add(WebSocketHttpHeaders.COOKIE, accessCookie(JWT.valid(USER_ID)));
		headers.setOrigin(ORIGIN);
		connectHeaders.set(CsrfCookie.HEADER, CSRF);
		return client.connectAsync(endpoint(), headers, connectHeaders, new StompSessionHandlerAdapter() {
			@Override
			public void afterConnected(StompSession session, StompHeaders connectedHeaders) {
				connected.complete(connectedHeaders);
			}

			@Override
			public void handleFrame(StompHeaders headers, Object payload) {
				error.complete(String.valueOf(headers.getFirst("message")));
			}
		}).get(5, TimeUnit.SECONDS);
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
			builder.buildAsync(endpoint(), NO_OP_LISTENER).get(5, TimeUnit.SECONDS).abort();
			return SWITCHING_PROTOCOLS;
		} catch (ExecutionException e) {
			if (e.getCause() instanceof WebSocketHandshakeException handshake) {
				return handshake.getResponse().statusCode();
			}
			throw new IllegalStateException(e);
		} catch (InterruptedException | TimeoutException e) {
			throw new IllegalStateException(e);
		}
	}

	private String accessCookie(String token) {
		return JwtCookieAuthenticator.COOKIE_NAME + "=" + token + "; " + CsrfCookie.NAME + "=" + CSRF;
	}

	private URI endpoint() {
		return URI.create("ws://127.0.0.1:" + port + "/ws");
	}
}
