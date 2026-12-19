package com.team12.platform.persist;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import com.team12.platform.chat.lua.ChatKeys;

/**
 * 실행 중인 Persister Worker가 Stream이 있는 방을 찾아 저장하고, 임대를 잡고 반납하는지 검증한다.
 */
@ActiveProfiles("persister")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
	"spring.flyway.enabled=true", "spring.data.redis.database=13",
	"qkok.persister.scan-interval=100ms", "qkok.persister.lease-renew-interval=100ms",
	"qkok.persister.poll-interval=50ms", "qkok.persister.idle-timeout=500ms"
})
class ChatPersistWorkerIntegrationTest {
	private static final Duration WAIT = Duration.ofSeconds(10);

	@Autowired
	private ChatPersistWorker worker;

	@Autowired
	private JdbcTemplate database;

	@Autowired
	private StringRedisTemplate redis;

	private final RedisScript<List> accept = RedisScript.of(new ClassPathResource("lua/accept_chat.lua"), List.class);
	private final List<Long> users = new ArrayList<>();
	private final List<Long> rooms = new ArrayList<>();

	@AfterEach
	void cleanUp() {
		for (long roomId : rooms) {
			redis.delete(List.of(ChatKeys.chat(roomId), ChatKeys.seq(roomId), ChatKeys.ended(roomId),
				PersisterLease.key(roomId)));
			waitUntil(() -> !worker.activeRooms().contains(roomId));
			database.update("DELETE FROM chat_messages WHERE chat_room_id = ?", roomId);
			database.update("DELETE FROM room_cursor WHERE chat_room_id = ?", roomId);
			database.update("DELETE FROM chat_rooms WHERE id = ?", roomId);
		}
		users.forEach(id -> database.update("DELETE FROM users WHERE id = ?", id));
	}

	@Test
	void findsRoomsWithNewChatsStoresThemAndReleasesTheLeaseWhenIdle() {
		long userId = insertUser();
		long roomId = insertRoom();
		accept(roomId, userId, "자동 저장 1");
		accept(roomId, userId, "자동 저장 2");

		waitUntil(() -> countChats(roomId) == 2);
		assertThat(database.queryForObject("SELECT last_stream_id FROM room_cursor WHERE chat_room_id = ?",
			String.class, roomId)).isNotEqualTo(RoomCursorRepository.START);

		waitUntil(() -> !worker.activeRooms().contains(roomId));
		assertThat(redis.hasKey(PersisterLease.key(roomId))).isFalse();

		accept(roomId, userId, "임대 반납 뒤 새 채팅");
		waitUntil(() -> countChats(roomId) == 3);
	}

	@Test
	void haltsOnlyTheRoomWithUnstorableDataAndKeepsOthersRunning() {
		long userId = insertUser();
		long broken = insertRoom();
		long healthy = insertRoom();
		redis.opsForStream().add(ChatKeys.chat(broken), Map.of("seq", "1", "userId", "not-a-number"));
		accept(healthy, userId, "정상 방");

		waitUntil(() -> worker.haltedRooms().contains(broken));
		waitUntil(() -> countChats(healthy) == 1);
		assertThat(redis.hasKey(PersisterLease.key(broken))).isFalse();
		assertThat(countChats(broken)).isZero();
	}

	@Test
	void leavesRoomLeasedByAnotherWorkerAlone() throws InterruptedException {
		long userId = insertUser();
		long roomId = insertRoom();
		redis.opsForValue().set(PersisterLease.key(roomId), "another-worker", Duration.ofSeconds(30));
		accept(roomId, userId, "다른 Worker의 방");

		Thread.sleep(700);
		assertThat(worker.activeRooms()).doesNotContain(roomId);
		assertThat(countChats(roomId)).isZero();

		redis.delete(PersisterLease.key(roomId));
		waitUntil(() -> countChats(roomId) == 1);
	}

	private void accept(long roomId, long userId, String text) {
		List<?> result = redis.execute(accept, List.of(ChatKeys.seq(roomId), ChatKeys.chat(roomId),
			ChatKeys.ended(roomId)), Long.toString(userId), "참여자", text, UUID.randomUUID().toString());
		assertThat(result).first().isEqualTo("OK");
	}

	private int countChats(long roomId) {
		return database.queryForObject("SELECT count(*) FROM chat_messages WHERE chat_room_id = ?", Integer.class,
			roomId);
	}

	private long insertRoom() {
		long hostId = insertUser();
		long roomId = database.queryForObject("""
			INSERT INTO chat_rooms (host_id, title, join_code, status) VALUES (?, '행사', ?, 'LIVE') RETURNING id
			""", Long.class, hostId, "W" + System.nanoTime());
		rooms.add(roomId);
		return roomId;
	}

	private long insertUser() {
		long id = database.queryForObject("""
			INSERT INTO users (provider, provider_subject, nickname) VALUES ('google', ?, '참여자') RETURNING id
			""", Long.class, "worker-" + System.nanoTime());
		users.add(id);
		return id;
	}

	private static void waitUntil(BooleanSupplier condition) {
		long deadline = System.nanoTime() + WAIT.toNanos();
		while (!condition.getAsBoolean()) {
			if (System.nanoTime() > deadline) {
				throw new AssertionError("조건을 " + WAIT.toSeconds() + "초 안에 만족하지 못했습니다.");
			}
			try {
				Thread.sleep(50);
			} catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new AssertionError(ex);
			}
		}
	}
}
