package com.team12.platform.giveaway.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import com.team12.platform.chat.lua.ChatKeys;
import com.team12.platform.common.exception.ApiException;
import com.team12.platform.common.realtime.RoomEventPublisher;
import com.team12.platform.giveaway.service.GiveawayService;
import com.team12.platform.room.service.RoomEndService;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 경품 카드 상태 동기화(PRIZE-05). API의 경품 생성·시작·마감이 커밋된 뒤에만 방 이벤트 채널로 나가는지 실제 Redis로 확인한다.
 */
@ActiveProfiles("api")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
	"FLYWAY_ENABLED=true", "spring.data.redis.database=9"
})
class GiveawayRoomEventsIntegrationTest {
	@Autowired
	private GiveawayService service;

	@Autowired
	private RoomEndService rooms;

	@Autowired
	private JdbcTemplate database;

	@Autowired
	private StringRedisTemplate redis;

	@Autowired
	private RedisConnectionFactory connections;

	@Autowired
	private JsonMapper json;

	private final BlockingQueue<JsonNode> received = new LinkedBlockingQueue<>();
	private final List<Long> users = new ArrayList<>();
	private RedisMessageListenerContainer subscriber;
	private long hostId;
	private long roomId;

	@BeforeEach
	void setUp() throws InterruptedException {
		hostId = insertUser();
		roomId = database.queryForObject("""
			INSERT INTO chat_rooms (host_id, title, join_code, status, started_at) VALUES (?, '행사', ?, 'LIVE', now())
			RETURNING id
			""", Long.class, hostId, "V" + System.nanoTime());
		database.update("INSERT INTO chat_room_participants (chat_room_id, user_id) VALUES (?, ?)", roomId, hostId);
		subscriber = new RedisMessageListenerContainer();
		subscriber.setConnectionFactory(connections);
		subscriber.addMessageListener((message, pattern) -> {
			JsonNode node = json.readTree(new String(message.getBody(), StandardCharsets.UTF_8));
			if (node.path("roomId").asLong() == roomId) {
				received.add(node.path("event"));
			}
		}, new ChannelTopic(RoomEventPublisher.CHANNEL));
		subscriber.afterPropertiesSet();
		subscriber.start();
		// 구독이 서버에 등록될 시간을 준다.
		Thread.sleep(300);
	}

	@AfterEach
	void cleanUp() throws Exception {
		subscriber.stop();
		subscriber.destroy();
		redis.delete(List.of(ChatKeys.chat(roomId), ChatKeys.seq(roomId), ChatKeys.ended(roomId)));
		database.update("DELETE FROM coupons WHERE giveaway_id IN (SELECT id FROM giveaways WHERE chat_room_id = ?)",
			roomId);
		database.update("DELETE FROM giveaways WHERE chat_room_id = ?", roomId);
		database.update("DELETE FROM chat_room_participants WHERE chat_room_id = ?", roomId);
		database.update("DELETE FROM chat_rooms WHERE id = ?", roomId);
		users.forEach(id -> database.update("DELETE FROM users WHERE id = ?", id));
	}

	@Test
	void announcesOpensAndClosesGiveawaysAfterCommit() throws InterruptedException {
		long firstCome = service.prepare(hostId, roomId, "FIRST_COME", "커피", 3).id();
		var announced = next();
		assertThat(announced.toString()).isEqualTo(("{\"type\":\"GIVEAWAY_ANNOUNCED\",\"giveawayId\":%d,"
			+ "\"giveawayType\":\"FIRST_COME\",\"prizeName\":\"커피\",\"capacity\":3,\"opensAt\":null,"
			+ "\"status\":\"SCHEDULED\"}").formatted(firstCome));

		database.update("INSERT INTO coupons (giveaway_id, code, image_key) VALUES (?, ?, 'image')", firstCome,
			(UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", ""));
		var started = service.start(hostId, firstCome);
		var opened = next();
		assertThat(opened.path("type").asString()).isEqualTo("GIVEAWAY_OPENED");
		assertThat(opened.path("giveawayId").asLong()).isEqualTo(firstCome);
		assertThat(opened.path("opensAt").asString()).isEqualTo(started.opensAt().toString());
		assertThat(opened.path("status").asString()).isEqualTo("OPEN");

		// 이미 시작한 경품을 다시 시작해도 상태가 바뀌지 않으므로 보내지 않는다.
		service.start(hostId, firstCome);

		long random = service.prepare(hostId, roomId, "RANDOM", "케이크", 1).id();
		assertThat(next().path("status").asString()).isEqualTo("OPEN");
		service.close(hostId, random);
		assertThat(next().toString()).isEqualTo(
			"{\"type\":\"GIVEAWAY_CLOSED\",\"giveawayId\":%d,\"winnerCount\":0,\"status\":\"CLOSED\"}"
				.formatted(random));
		assertThat(received.poll(300, TimeUnit.MILLISECONDS)).isNull();
	}

	@Test
	void doesNotPublishWhenTheTransactionRollsBack() throws InterruptedException {
		long firstCome = service.prepare(hostId, roomId, "FIRST_COME", "커피", 3).id();
		next();

		// 재고가 없으면 시작이 거절되고 트랜잭션이 롤백된다.
		assertThatThrownBy(() -> service.start(hostId, firstCome)).isInstanceOf(ApiException.class);

		assertThat(received.poll(500, TimeUnit.MILLISECONDS)).isNull();
	}

	@Test
	void announcesTheEventEndOnceAfterCommit() throws InterruptedException {
		service.prepare(hostId, roomId, "RANDOM", "케이크", 1);
		next();

		// 진행 중 경품의 취소는 따로 보내지 않고 EVENT_ENDED로 갈음한다.
		rooms.end(roomId, hostId);
		assertThat(next().toString()).isEqualTo("{\"type\":\"EVENT_ENDED\"}");
		assertThat(received.poll(300, TimeUnit.MILLISECONDS)).isNull();

		// 이미 종료한 행사를 다시 종료해도 상태가 바뀌지 않으므로 보내지 않는다.
		rooms.end(roomId, hostId);
		assertThat(received.poll(500, TimeUnit.MILLISECONDS)).isNull();
	}

	private JsonNode next() throws InterruptedException {
		JsonNode event = received.poll(Duration.ofSeconds(5).toMillis(), TimeUnit.MILLISECONDS);
		assertThat(event).as("방 이벤트 수신").isNotNull();
		return event;
	}

	private long insertUser() {
		long id = database.queryForObject("""
			INSERT INTO users (provider, provider_subject, nickname) VALUES ('google', ?, '호스트') RETURNING id
			""", Long.class, "events-" + System.nanoTime());
		users.add(id);
		return id;
	}
}
