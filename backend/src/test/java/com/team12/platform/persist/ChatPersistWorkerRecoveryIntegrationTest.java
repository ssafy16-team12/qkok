package com.team12.platform.persist;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

import com.team12.platform.chat.lua.ChatKeys;

import io.micrometer.core.instrument.MeterRegistry;

/**
 * 실행 중인 Persister Worker의 오류 분류·재시도·멈춤·경보 지표(CHAT-11)를 실제 PostgreSQL·Redis로 검증한다.
 */
@ActiveProfiles("persister")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
	"spring.flyway.enabled=true", "spring.data.redis.database=11", "spring.datasource.hikari.maximum-pool-size=4",
	"qkok.persister.scan-interval=100ms", "qkok.persister.lease-renew-interval=100ms",
	"qkok.persister.poll-interval=50ms", "qkok.persister.idle-timeout=500ms",
	"qkok.persister.retry-initial-delay=20ms", "qkok.persister.retry-max-delay=100ms",
	"qkok.persister.retry-alert-after=200ms", "qkok.persister.shutdown-wait=300ms"
})
class ChatPersistWorkerRecoveryIntegrationTest {
	private static final Duration WAIT = Duration.ofSeconds(10);

	@Autowired
	private ChatPersistWorker worker;

	@Autowired
	private ControllableHandler handler;

	@Autowired
	private MeterRegistry meters;

	@Autowired
	private JdbcTemplate database;

	@Autowired
	private StringRedisTemplate redis;

	private final RedisScript<List> accept = RedisScript.of(new ClassPathResource("lua/accept_chat.lua"), List.class);
	private final List<Long> users = new ArrayList<>();
	private final List<Long> rooms = new ArrayList<>();

	@BeforeEach
	void resetHandler() {
		handler.behavior = chats -> {
			assertThat(chats).isNotEmpty();
		};
	}

	@AfterEach
	void cleanUp() {
		handler.behavior = chats -> {
			assertThat(chats).isNotEmpty();
		};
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
	void retriesTransientFailuresWithBackoffAndFinishesTheBatch() {
		var failures = new AtomicInteger();
		handler.behavior = chats -> {
			if (failures.incrementAndGet() <= 3) {
				throw new CannotAcquireLockException("lock timeout");
			}
		};
		double retriesBefore = retries();
		long userId = insertUser();
		long roomId = insertRoom();
		accept(roomId, userId);

		waitUntil(() -> countChats(roomId) == 1);

		assertThat(failures.get()).isEqualTo(4);
		assertThat(retries() - retriesBefore).isGreaterThanOrEqualTo(3);
		assertThat(worker.haltedRooms()).doesNotContain(roomId);
	}

	@Test
	void keepsTheFailureStreakWhenTheLeaseIsLostAndTheRoomIsTakenAgain() throws InterruptedException {
		handler.behavior = chats -> {
			throw new CannotAcquireLockException("redis and db unavailable");
		};
		double alertsBefore = meters.get(ChatPersistWorker.RETRY_ALERTS).counter().count();
		long userId = insertUser();
		long roomId = insertRoom();
		accept(roomId, userId);
		waitUntil(() -> worker.failingSince(roomId) != null);
		Long since = worker.failingSince(roomId);

		// 임대를 계속 잃게 해 방 작업이 끝나고 다시 맡아지게 한다. 경보 기준(200ms)보다 길게 이어진다.
		long deadline = System.nanoTime() + Duration.ofMillis(1_500).toNanos();
		while (System.nanoTime() < deadline) {
			redis.delete(PersisterLease.key(roomId));
			Thread.sleep(30);
		}

		assertThat(worker.failingSince(roomId)).isEqualTo(since);
		assertThat(meters.get(ChatPersistWorker.RETRY_ALERTS).counter().count()).isGreaterThan(alertsBefore);

		handler.behavior = chats -> {
			assertThat(chats).isNotEmpty();
		};
		waitUntil(() -> countChats(roomId) == 1);
		assertThat(worker.failingSince(roomId)).isNull();
	}

	@Test
	void recordsOnlyPersistedBatchesInTheBatchTimer() throws InterruptedException {
		long batchesBefore = meters.get(ChatPersistWorker.BATCH_TIMER).timer().count();
		long idleBefore = meters.get(ChatPersistWorker.IDLE_POLL_TIMER).timer().count();
		long userId = insertUser();
		long roomId = insertRoom();
		accept(roomId, userId);
		waitUntil(() -> countChats(roomId) == 1);
		// 새 채팅이 없는 동안 빈 조회가 이어진다(poll 50ms, idle 500ms).
		Thread.sleep(300);

		assertThat(meters.get(ChatPersistWorker.BATCH_TIMER).timer().count() - batchesBefore).isOne();
		assertThat(meters.get(ChatPersistWorker.IDLE_POLL_TIMER).timer().count() - idleBefore).isGreaterThan(1);
	}

	@Test
	void retriesWhenTheHandlerAsksForIt() {
		var failures = new AtomicInteger();
		handler.behavior = chats -> {
			if (failures.incrementAndGet() == 1) {
				throw new RetryableBatchException("coupon expired while judging");
			}
		};
		long userId = insertUser();
		long roomId = insertRoom();
		accept(roomId, userId);

		waitUntil(() -> countChats(roomId) == 1);
		assertThat(worker.haltedRooms()).doesNotContain(roomId);
	}

	@Test
	void haltsTheRoomOnUnexpectedFailureAndRaisesTheGauge() {
		handler.behavior = chats -> {
			throw new IllegalStateException("bug");
		};
		long userId = insertUser();
		long roomId = insertRoom();
		accept(roomId, userId);

		waitUntil(() -> worker.haltedRooms().contains(roomId));

		assertThat(countChats(roomId)).isZero();
		assertThat(cursor(roomId)).isEqualTo(RoomCursorRepository.START);
		assertThat(meters.get(ChatPersistWorker.HALTED_ROOMS).gauge().value()).isGreaterThanOrEqualTo(1);
		assertThat(meters.get(ChatPersistWorker.HALTS).counter().count()).isGreaterThanOrEqualTo(1);
	}

	@Test
	void haltsTheRoomOnSequenceConflict() {
		long userId = insertUser();
		long roomId = insertRoom();
		database.update("""
			INSERT INTO chat_messages (chat_room_id, chat_seq, user_id, content, client_msg_id, received_at)
			VALUES (?, 1, ?, '이미 저장된 순번', 'restored', ?)
			""", roomId, userId, OffsetDateTime.now());
		accept(roomId, userId);

		waitUntil(() -> worker.haltedRooms().contains(roomId));

		assertThat(countChats(roomId)).isOne();
		assertThat(cursor(roomId)).isEqualTo(RoomCursorRepository.START);
	}

	@Test
	@DirtiesContext
	void doesNotCommitAPartialBatchWhenShutdownInterruptsIt() {
		var entered = new AtomicInteger();
		handler.behavior = chats -> {
			entered.incrementAndGet();
			try {
				Thread.sleep(5_000);
			} catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new IllegalStateException("종료로 중단", ex);
			}
		};
		long userId = insertUser();
		long roomId = insertRoom();
		accept(roomId, userId);
		waitUntil(() -> entered.get() == 1);

		// 종료 대기 시간(300ms)을 넘기면 진행 중 묶음을 중단한다. 한 트랜잭션이라 채팅도 커서도 남지 않는다.
		worker.stop();
		waitUntil(() -> !worker.activeRooms().contains(roomId));

		assertThat(countChats(roomId)).isZero();
		assertThat(cursor(roomId)).isEqualTo(RoomCursorRepository.START);
	}

	private double retries() {
		return meters.get(ChatPersistWorker.RETRIES).counter().count();
	}

	private String cursor(long roomId) {
		return database.queryForList("SELECT last_stream_id FROM room_cursor WHERE chat_room_id = ?", String.class,
			roomId).stream().findFirst().orElse(RoomCursorRepository.START);
	}

	private void accept(long roomId, long userId) {
		List<?> result = redis.execute(accept, List.of(ChatKeys.seq(roomId), ChatKeys.chat(roomId),
			ChatKeys.ended(roomId)), Long.toString(userId), "참여자", "채팅", UUID.randomUUID().toString());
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
			""", Long.class, hostId, "E" + System.nanoTime());
		rooms.add(roomId);
		return roomId;
	}

	private long insertUser() {
		long id = database.queryForObject("""
			INSERT INTO users (provider, provider_subject, nickname) VALUES ('google', ?, '참여자') RETURNING id
			""", Long.class, "recovery-" + System.nanoTime());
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

	@TestConfiguration
	static class HandlerConfiguration {
		@Bean
		ControllableHandler controllableHandler() {
			return new ControllableHandler();
		}
	}

	/**
	 * 판정 처리기 자리에서 테스트마다 오류를 만든다.
	 */
	static class ControllableHandler implements PersistedChatHandler {
		volatile Consumer<List<PersistedChat>> behavior = chats -> {
			assertThat(chats).isNotEmpty();
		};

		@Override
		public void onPersisted(long roomId, List<PersistedChat> chats) {
			behavior.accept(chats);
		}
	}
}
