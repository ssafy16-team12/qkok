package com.team12.platform.chat.ws;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Type;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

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
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import com.team12.platform.chat.lua.ChatAcceptResult;
import com.team12.platform.chat.lua.ChatAcceptanceService;
import com.team12.platform.chat.lua.ChatKeys;
import com.team12.platform.common.security.CsrfCookie;
import com.team12.platform.common.security.JwtCookieAuthenticator;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@ActiveProfiles("chat")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "FLYWAY_ENABLED=false")
class ChatBroadcastIntegrationTest {
	private static final String ORIGIN = "https://qkok.example";
	private static final String SCHEMA = "chat_broadcast_" + UUID.randomUUID().toString().replace("-", "");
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

	@Autowired
	private ChatAcceptanceService acceptance;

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
	@DisplayName("승인 직전 DB 저장 전 채팅은 개인 이력으로, 이후 채팅은 실시간 배치로 받는다")
	void broadcastsChatsAcceptedAfterJoin() throws Exception {
		long hostId = insertUser("broadcast-host", "호스트");
		long userId = insertUser("broadcast-user", "참여자");
		long roomId = database.queryForObject("""
			INSERT INTO chat_rooms (host_id, title, join_code, status)
			VALUES (?, '테스트 행사', 'BCAST001', 'LIVE')
			RETURNING id
			""", Long.class, hostId);
		database.update("INSERT INTO chat_room_participants (chat_room_id, user_id) VALUES (?, ?)", roomId, userId);
		// 스키마는 매번 새로 만들어 방 id가 다시 1부터 시작하지만 Redis는 이전 실행의 키가 남아 있다
		redis.delete(List.of(ChatKeys.seq(roomId), ChatKeys.chat(roomId), ChatKeys.ended(roomId)));
		accept(roomId, hostId, "입장 전 채팅");

		var client = new WebSocketStompClient(new StandardWebSocketClient());
		var personal = new LinkedBlockingQueue<String>();
		var room = new LinkedBlockingQueue<String>();
		try {
			StompSession session = connect(client, userId);
			session.subscribe("/user/queue/events", collectInto(personal));
			awaitPersonalQueue(userId, personal);
			session.subscribe("/topic/events/" + roomId, collectInto(room));

			JsonNode joined = JSON.readTree(personal.poll(5, TimeUnit.SECONDS));
			assertThat(joined.get("type").asString()).isEqualTo("ROOM_JOINED");
			assertThat(joined.get("fromSeq").asLong()).isEqualTo(1);

			assertThat(joined.get("recent").size()).isEqualTo(1);
			assertThat(joined.at("/recent/0/text").asString()).isEqualTo("입장 전 채팅");
			assertThat(joined.at("/recent/0/ownClientMsgId").isNull()).isTrue();

			long seq = accept(roomId, hostId, "입장 후 채팅");

			JsonNode batch = JSON.readTree(room.poll(5, TimeUnit.SECONDS));
			assertThat(batch.get("type").asString()).isEqualTo("CHAT_BATCH");
			JsonNode items = batch.get("items");
			assertThat(items.size()).isEqualTo(1);
			assertThat(items.get(0).get("seq").asLong()).isEqualTo(seq).isGreaterThan(1);
			assertThat(items.get(0).get("text").asString()).isEqualTo("입장 후 채팅");
			assertThat(items.get(0).get("nickname").asString()).isEqualTo("호스트");
			assertThat(Instant.parse(items.get(0).get("acceptedAt").asString())).isNotNull();
		} finally {
			client.stop();
		}
	}

	@Test
	@DisplayName("방 구독이 개인 결과 구독보다 먼저 등록되어도 ROOM_JOINED를 받는다")
	void deliversRoomJoinedWhenRoomSubscriptionComesFirst() throws Exception {
		long hostId = insertUser("broadcast-host-2", "호스트2");
		long userId = insertUser("broadcast-user-2", "참여자2");
		long roomId = database.queryForObject("""
			INSERT INTO chat_rooms (host_id, title, join_code, status)
			VALUES (?, '테스트 행사', 'BCAST002', 'LIVE')
			RETURNING id
			""", Long.class, hostId);
		database.update("INSERT INTO chat_room_participants (chat_room_id, user_id) VALUES (?, ?)", roomId, userId);
		redis.delete(List.of(ChatKeys.seq(roomId), ChatKeys.chat(roomId), ChatKeys.ended(roomId)));

		var client = new WebSocketStompClient(new StandardWebSocketClient());
		var personal = new LinkedBlockingQueue<String>();
		try {
			StompSession session = connect(client, userId);
			session.subscribe("/topic/events/" + roomId, collectInto(new LinkedBlockingQueue<>()));
			Thread.sleep(300);
			session.subscribe("/user/queue/events", collectInto(personal));

			JsonNode joined = JSON.readTree(personal.poll(5, TimeUnit.SECONDS));
			assertThat(joined.get("type").asString()).isEqualTo("ROOM_JOINED");
			assertThat(joined.get("roomId").asLong()).isEqualTo(roomId);
			assertThat(joined.get("recent").size()).isZero();
		} finally {
			client.stop();
		}
	}

	@Autowired
	private RecentChatHistory history;

	@Test
	@DisplayName("정리된 Stream의 앞부분은 DB로 채우고 커서 뒤는 Redis에서 가져와 최근 50건만 복원한다")
	void combinesStoredAndPendingWithoutDuplicates() {
		long hostId = insertUser("history-host", "진행자");
		long roomId = database.queryForObject("""
			INSERT INTO chat_rooms (host_id, title, join_code, status)
			VALUES (?, '이력', 'HIST0001', 'LIVE') RETURNING id
			""", Long.class, hostId);
		redis.delete(List.of(ChatKeys.seq(roomId), ChatKeys.chat(roomId), ChatKeys.ended(roomId)));
		database.update("""
			INSERT INTO chat_messages (chat_room_id, chat_seq, user_id, content, client_msg_id, received_at, deleted_at)
			SELECT ?, seq, ?, '이전' || seq, 'id' || seq, now(), CASE WHEN seq = 52 THEN now() END
			FROM generate_series(1, 52) seq
			""", roomId, hostId);
		database.update("INSERT INTO room_cursor (chat_room_id, last_chat_seq) VALUES (?, 52)", roomId);
		redis.opsForValue().set(ChatKeys.seq(roomId), "51");
		accept(roomId, hostId, "삭제된 채팅의 Redis 사본");
		String clientMsgId = UUID.randomUUID().toString();
		acceptance.accept(roomId, hostId, "진행자", "저장 전", clientMsgId);

		var joined = history.read(roomId, hostId);
		assertThat(joined.fromSeq()).isEqualTo(53);
		assertThat(joined.recent()).hasSize(50);
		assertThat(joined.recent()).extracting(RecentChatHistory.Item::seq)
			.isSorted().doesNotHaveDuplicates().doesNotContain(52L);
		assertThat(joined.recent().getFirst().seq()).isEqualTo(3);
		assertThat(joined.recent().getFirst().ownClientMsgId()).isEqualTo("id3");
		assertThat(joined.recent().getLast().ownClientMsgId()).isEqualTo(clientMsgId);
		assertThat(joined.recent().getLast().text()).isEqualTo("저장 전");

		redis.delete(List.of(ChatKeys.seq(roomId), ChatKeys.chat(roomId)));
		var stored = history.read(roomId, hostId);
		assertThat(stored.fromSeq()).isEqualTo(52);
		assertThat(stored.recent()).hasSize(50);
		assertThat(stored.recent().getLast().seq()).isEqualTo(51);

		database.update("UPDATE chat_rooms SET status = 'ENDED' WHERE id = ?", roomId);
		assertThat(history.read(roomId, hostId).recent()).isEmpty();
	}

	private long accept(long roomId, long userId, String text) {
		var result = acceptance.accept(roomId, userId, "호스트", text, UUID.randomUUID().toString());
		return ((ChatAcceptResult.Accepted)result).seq();
	}

	private void awaitPersonalQueue(long userId, LinkedBlockingQueue<String> frames) throws Exception {
		// SUBSCRIBE는 비동기로 등록되므로 개인 주소로 보낸 확인 메시지가 도착할 때까지 기다린다
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
		while (System.nanoTime() < deadline) {
			broker.convertAndSendToUser(Long.toString(userId), "/queue/events",
				PING.getBytes(StandardCharsets.UTF_8));
			if (PING.equals(frames.poll(100, TimeUnit.MILLISECONDS))) {
				Thread.sleep(200);
				frames.clear();
				return;
			}
		}
		throw new AssertionError("개인 주소 구독이 5초 안에 등록되지 않았다");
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
				// 수신은 구독 핸들러로 확인하므로 세션 이벤트는 처리하지 않는다
			}).get(5, TimeUnit.SECONDS);
	}
}
