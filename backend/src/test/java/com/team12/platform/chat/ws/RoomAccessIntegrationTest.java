package com.team12.platform.chat.ws;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Type;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import com.team12.platform.common.security.CsrfCookie;
import com.team12.platform.common.security.JwtCookieAuthenticator;

@ActiveProfiles("chat")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "FLYWAY_ENABLED=false")
class RoomAccessIntegrationTest {
	private static final String ORIGIN = "https://qkok.example";
	private static final String SCHEMA = "room_access_" + UUID.randomUUID().toString().replace("-", "");
	private static final TestJwt JWT = TestJwt.create();

	@LocalServerPort
	private int port;

	@Autowired
	private JdbcTemplate database;

	@Autowired
	private SimpMessagingTemplate broker;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.hikari.schema", () -> SCHEMA);
		JWT.register(registry);
		registry.add("qkok.chat.allowed-origins", () -> ORIGIN);
	}

	@BeforeAll
	static void createSchema(
		@Autowired
		JdbcTemplate database,
		@Autowired
		DataSource dataSource) {
		database.execute("CREATE SCHEMA " + SCHEMA);
		new ResourceDatabasePopulator(new ClassPathResource("db/migration/V2__create_core_schema.sql"),
			new ClassPathResource("db/migration/V6__add_room_cursor.sql"))
			.execute(dataSource);
	}

	@AfterAll
	static void dropSchema(
		@Autowired
		JdbcTemplate database) {
		database.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
	}

	@Test
	@DisplayName("입장한 사용자는 방을 구독하고 방송을 실제로 받는다")
	void participantReceivesRoomBroadcast() throws Exception {
		long hostId = insertUser("access-host-1", "호스트");
		long userId = insertUser("access-user-1", "참여자");
		long roomId = insertRoom(hostId, "ACCESS001");
		insertParticipant(roomId, userId);
		var client = new WebSocketStompClient(new StandardWebSocketClient());
		var error = new CompletableFuture<String>();
		var delivered = new CompletableFuture<Object>();
		try {
			StompSession session = connect(client, userId, error);
			session.subscribe("/topic/events/" + roomId, collectInto(delivered));

			broadcastUntilDelivered(roomId, delivered);

			assertThat(delivered).isDone();
			assertThat(error).isNotDone();
		} finally {
			client.stop();
		}
	}

	@Test
	@DisplayName("입장하지 않은 사용자의 방 구독은 ERROR로 거절되고 방송을 받지 못한다")
	void rejectsNonParticipantSubscription() throws Exception {
		long hostId = insertUser("access-host-2", "호스트2");
		long userId = insertUser("access-user-2", "비참여자");
		long roomId = insertRoom(hostId, "ACCESS002");
		var client = new WebSocketStompClient(new StandardWebSocketClient());
		var error = new CompletableFuture<String>();
		var delivered = new CompletableFuture<Object>();
		try {
			StompSession session = connect(client, userId, error);
			session.subscribe("/topic/events/" + roomId, collectInto(delivered));

			assertThat(error.get(5, TimeUnit.SECONDS)).isNotNull();
			broker.convertAndSend("/topic/events/" + roomId, "hello".getBytes(StandardCharsets.UTF_8));
			assertThat(delivered).isNotDone();
		} finally {
			client.stop();
		}
	}

	private void broadcastUntilDelivered(long roomId, CompletableFuture<Object> delivered) throws Exception {
		// SUBSCRIBE는 비동기로 등록되므로 받을 때까지 최대 5초 동안 다시 보낸다
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
		while (!delivered.isDone() && System.nanoTime() < deadline) {
			broker.convertAndSend("/topic/events/" + roomId, "hello".getBytes(StandardCharsets.UTF_8));
			try {
				delivered.get(100, TimeUnit.MILLISECONDS);
			} catch (TimeoutException e) {
				// 아직 구독이 등록되지 않았다
			}
		}
	}

	private StompFrameHandler collectInto(CompletableFuture<Object> delivered) {
		return new StompFrameHandler() {
			@Override
			public Type getPayloadType(StompHeaders headers) {
				return byte[].class;
			}

			@Override
			public void handleFrame(StompHeaders headers, Object payload) {
				delivered.complete(payload);
			}
		};
	}

	private StompSession connect(WebSocketStompClient client, long userId, CompletableFuture<String> error)
		throws Exception {
		var headers = new WebSocketHttpHeaders();
		String csrf = UUID.randomUUID().toString();
		headers.add(WebSocketHttpHeaders.COOKIE,
			JwtCookieAuthenticator.COOKIE_NAME + "=" + JWT.valid(userId) + "; " + CsrfCookie.NAME + "=" + csrf);
		headers.setOrigin(ORIGIN);
		var connectHeaders = new StompHeaders();
		connectHeaders.set(CsrfCookie.HEADER, csrf);
		return client.connectAsync(endpoint(), headers, connectHeaders, new StompSessionHandlerAdapter() {
			@Override
			public void handleFrame(StompHeaders headers, Object payload) {
				error.complete(String.valueOf(headers.getFirst("message")));
			}
		}).get(5, TimeUnit.SECONDS);
	}

	private URI endpoint() {
		return URI.create("ws://127.0.0.1:" + port + "/ws");
	}

	private long insertUser(String subject, String nickname) {
		return database.queryForObject("""
			INSERT INTO users (provider, provider_subject, nickname)
			VALUES ('google', ?, ?)
			RETURNING id
			""", Long.class, subject, nickname);
	}

	private long insertRoom(long hostId, String joinCode) {
		return database.queryForObject("""
			INSERT INTO chat_rooms (host_id, title, join_code)
			VALUES (?, '테스트 행사', ?)
			RETURNING id
			""", Long.class, hostId, joinCode);
	}

	private void insertParticipant(long roomId, long userId) {
		database.update("""
			INSERT INTO chat_room_participants (chat_room_id, user_id)
			VALUES (?, ?)
			""", roomId, userId);
	}
}
