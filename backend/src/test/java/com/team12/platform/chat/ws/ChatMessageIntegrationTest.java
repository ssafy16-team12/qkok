package com.team12.platform.chat.ws;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Type;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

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
import org.springframework.data.redis.core.StringRedisTemplate;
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
import org.springframework.util.MimeTypeUtils;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import com.team12.platform.chat.lua.ChatKeys;
import com.team12.platform.common.security.CsrfCookie;
import com.team12.platform.common.security.JwtCookieAuthenticator;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@ActiveProfiles("chat")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "FLYWAY_ENABLED=false")
class ChatMessageIntegrationTest {
	private static final String ORIGIN = "https://qkok.example";
	private static final String SCHEMA = "chat_message_" + UUID.randomUUID().toString().replace("-", "");
	private static final TestJwt JWT = TestJwt.create();
	private static final JsonMapper JSON = JsonMapper.builder().build();
	private static final String PING = "ping";

	@LocalServerPort
	private int port;

	@Autowired
	private JdbcTemplate database;

	@Autowired
	private StringRedisTemplate redis;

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
	@DisplayName("진행 중인 방에 보낸 채팅은 보낸 연결에 CHAT_ACCEPTED로 응답한다")
	void acceptsChatInLiveRoom() throws Exception {
		long roomId = roomWithParticipant("LIVE", "chat-live", "MSG00001");
		String clientMsgId = UUID.randomUUID().toString();

		JsonNode reply = sendAndAwaitReply(roomId, clientMsgId);

		assertThat(reply.get("type").asString()).isEqualTo("CHAT_ACCEPTED");
		assertThat(reply.get("clientMsgId").asString()).isEqualTo(clientMsgId);
		assertThat(reply.get("seq").asLong()).isEqualTo(1);
		assertThat(Instant.parse(reply.get("acceptedAt").asString())).isNotNull();
	}

	@Test
	@DisplayName("시작 전 방에 보낸 채팅은 EVENT_NOT_LIVE로 거절되고 seq와 Stream은 그대로다")
	void rejectsChatBeforeStart() throws Exception {
		long roomId = roomWithParticipant("SCHEDULED", "chat-scheduled", "MSG00002");

		JsonNode reply = sendAndAwaitReply(roomId, UUID.randomUUID().toString());

		assertThat(reply.get("type").asString()).isEqualTo("CHAT_REJECTED");
		assertThat(reply.get("reason").asString()).isEqualTo("EVENT_NOT_LIVE");
		assertThat(redis.hasKey(ChatKeys.seq(roomId))).isFalse();
		assertThat(redis.opsForStream().size(ChatKeys.chat(roomId))).isZero();
	}

	private JsonNode sendAndAwaitReply(long roomId, String clientMsgId) throws Exception {
		return sendAndAwaitReplies(roomId, List.of(clientMsgId)).getFirst();
	}

	private List<JsonNode> sendAndAwaitReplies(long roomId, List<String> clientMsgIds) throws Exception {
		long userId = userOf(roomId);
		var client = new WebSocketStompClient(new StandardWebSocketClient());
		var frames = new LinkedBlockingQueue<String>();
		try {
			StompSession session = connect(client, userId);
			session.subscribe("/user/queue/events", collectInto(frames));
			session.subscribe("/topic/events/" + roomId, collectInto(new LinkedBlockingQueue<>()));
			awaitPersonalQueue(userId, frames);

			var headers = new StompHeaders();
			headers.setDestination("/app/events/" + roomId + "/chat");
			headers.setContentType(MimeTypeUtils.APPLICATION_JSON);
			for (String clientMsgId : clientMsgIds) {
				session.send(headers, JSON.writeValueAsBytes(new ChatSendRequest(clientMsgId, "안녕하세요")));
			}

			var replies = new ArrayList<JsonNode>();
			while (replies.size() < clientMsgIds.size()) {
				String reply = frames.poll(5, TimeUnit.SECONDS);
				assertThat(reply).as("접수 응답").isNotNull();
				if (PING.equals(reply)) {
					continue;
				}
				// 같은 개인 큐로 오는 ROOM_JOINED 같은 다른 이벤트는 세지 않는다
				JsonNode event = JSON.readTree(reply);
				String type = event.get("type").asString();
				if (("CHAT_ACCEPTED".equals(type) || "CHAT_REJECTED".equals(type))
					&& clientMsgIds.contains(event.get("clientMsgId").asString())) {
					replies.add(event);
				}
			}
			return replies;
		} finally {
			client.stop();
		}
	}

	private void awaitPersonalQueue(long userId, LinkedBlockingQueue<String> frames) throws Exception {
		// SUBSCRIBE는 비동기로 등록되므로 개인 주소로 보낸 확인 메시지가 도착할 때까지 기다린다
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
		while (System.nanoTime() < deadline) {
			broker.convertAndSendToUser(Long.toString(userId), "/queue/events",
				PING.getBytes(StandardCharsets.UTF_8));
			if (PING.equals(frames.poll(100, TimeUnit.MILLISECONDS))) {
				frames.clear();
				return;
			}
		}
		throw new AssertionError("개인 주소 구독이 5초 안에 등록되지 않았다");
	}

	@Test
	@DisplayName("5초 안에 6건을 보내면 5건만 접수되고 1건은 RATE_LIMITED와 남은 초로 거절된다")
	void rateLimitsSixthChatInWindow() throws Exception {
		long roomId = roomWithParticipant("LIVE", "chat-rate", "MSG00003");
		var clientMsgIds = IntStream.range(0, 6).mapToObj(i -> UUID.randomUUID().toString()).toList();

		// 같은 연결의 SEND도 서버에서 병렬로 처리되므로 어느 것이 거절될지는 정하지 않는다
		var replies = sendAndAwaitReplies(roomId, clientMsgIds);

		assertThat(replies).filteredOn(reply -> "CHAT_ACCEPTED".equals(reply.get("type").asString())).hasSize(5);
		var limited = replies.stream().filter(reply -> "CHAT_REJECTED".equals(reply.get("type").asString()))
			.toList();
		assertThat(limited).hasSize(1);
		assertThat(limited.getFirst().get("reason").asString()).isEqualTo("RATE_LIMITED");
		assertThat(limited.getFirst().get("retryAfterSeconds").asInt()).isBetween(1, 5);
	}

	@Test
	@DisplayName("응답을 못 받아 같은 clientMsgId로 다시 보내면 처음과 같은 순번으로 CHAT_ACCEPTED를 받는다")
	void resendReturnsFirstResult() throws Exception {
		long roomId = roomWithParticipant("LIVE", "chat-resend", "MSG00004");
		String clientMsgId = UUID.randomUUID().toString();

		JsonNode first = sendAndAwaitReply(roomId, clientMsgId);
		JsonNode resend = sendAndAwaitReply(roomId, clientMsgId);

		assertThat(resend.get("type").asString()).isEqualTo("CHAT_ACCEPTED");
		assertThat(resend.get("seq").asLong()).isEqualTo(first.get("seq").asLong());
		assertThat(resend.get("acceptedAt").asString()).isEqualTo(first.get("acceptedAt").asString());
		assertThat(redis.opsForStream().size(ChatKeys.chat(roomId))).isEqualTo(1);
	}

	private long roomWithParticipant(String status, String subject, String joinCode) {
		long hostId = insertUser(subject + "-host", subject + "호스트");
		long userId = insertUser(subject + "-user", subject + "참여자");
		long roomId = database.queryForObject("""
			INSERT INTO chat_rooms (host_id, title, join_code, status)
			VALUES (?, '테스트 행사', ?, ?)
			RETURNING id
			""", Long.class, hostId, joinCode, status);
		database.update("INSERT INTO chat_room_participants (chat_room_id, user_id) VALUES (?, ?)", roomId, userId);
		// 스키마는 매번 새로 만들어 방 id가 다시 1부터 시작하지만 Redis는 이전 실행의 키가 남아 있다
		redis.delete(List.of(ChatKeys.seq(roomId), ChatKeys.chat(roomId), ChatKeys.ended(roomId),
			ChatKeys.rateLimit(roomId, userId)));
		redis.delete(redis.keys("room:{" + roomId + "}:dedup:*"));
		return roomId;
	}

	private long userOf(long roomId) {
		return database.queryForObject(
			"SELECT user_id FROM chat_room_participants WHERE chat_room_id = ?", Long.class, roomId);
	}

	private long insertUser(String subject, String nickname) {
		return database.queryForObject("""
			INSERT INTO users (provider, provider_subject, nickname)
			VALUES ('google', ?, ?)
			RETURNING id
			""", Long.class, subject, nickname);
	}

	private StompFrameHandler collectInto(LinkedBlockingQueue<String> frames) {
		return new StompFrameHandler() {
			@Override
			public Type getPayloadType(StompHeaders headers) {
				return byte[].class;
			}

			@Override
			public void handleFrame(StompHeaders headers, Object payload) {
				frames.add(new String((byte[])payload, StandardCharsets.UTF_8));
			}
		};
	}

	private StompSession connect(WebSocketStompClient client, long userId) throws Exception {
		var headers = new WebSocketHttpHeaders();
		String csrf = UUID.randomUUID().toString();
		headers.add(WebSocketHttpHeaders.COOKIE,
			JwtCookieAuthenticator.COOKIE_NAME + "=" + JWT.valid(userId) + "; " + CsrfCookie.NAME + "=" + csrf);
		headers.setOrigin(ORIGIN);
		var connectHeaders = new StompHeaders();
		connectHeaders.set(CsrfCookie.HEADER, csrf);
		return client.connectAsync(URI.create("ws://127.0.0.1:" + port + "/ws"), headers, connectHeaders,
			new StompSessionHandlerAdapter() {
				// 접수 응답은 구독 핸들러로 받으므로 세션 이벤트는 처리하지 않는다
			}).get(5, TimeUnit.SECONDS);
	}
}
