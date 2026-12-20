package com.team12.platform.persist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import com.team12.platform.chat.lua.ChatKeys;
import com.team12.platform.persist.ChatBatchPersister.BatchResult;

/**
 * 실제 PostgreSQL·Redis에서 채팅 묶음 저장(CHAT-09)을 검증한다. Stream에는 채팅 접수 Lua로 레코드를 넣어 접수 형식 그대로 읽는다.
 */
@ActiveProfiles("persister")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
	"spring.flyway.enabled=true", "spring.data.redis.database=12", "qkok.persister.enabled=false",
	"qkok.persister.batch-size=3", "spring.datasource.hikari.maximum-pool-size=4"
})
class ChatBatchPersisterIntegrationTest {
	@Autowired
	private ChatBatchPersister persister;

	@Autowired
	private RoomCursorRepository cursors;

	@Autowired
	private JdbcTemplate database;

	@Autowired
	private StringRedisTemplate redis;

	@Autowired
	private RecordingHandler handler;

	@Autowired
	private ChatPersistProgress progress;

	@Autowired
	private org.springframework.transaction.support.TransactionTemplate transactions;

	private final RedisScript<List> accept = RedisScript.of(new ClassPathResource("lua/accept_chat.lua"), List.class);
	private long hostId;
	private long userId;
	private long roomId;

	@BeforeEach
	void setUp() {
		hostId = insertUser("host");
		userId = insertUser("participant");
		roomId = database.queryForObject("""
			INSERT INTO chat_rooms (host_id, title, join_code, status) VALUES (?, '행사', ?, 'LIVE') RETURNING id
			""", Long.class, hostId, "P" + System.nanoTime());
		cursors.ensure(roomId);
		handler.reset();
	}

	@AfterEach
	void cleanUp() {
		redis.delete(List.of(ChatKeys.chat(roomId), ChatKeys.seq(roomId), ChatKeys.ended(roomId)));
		database.update("DELETE FROM chat_messages WHERE chat_room_id = ?", roomId);
		database.update("DELETE FROM room_cursor WHERE chat_room_id = ?", roomId);
		database.update("DELETE FROM chat_rooms WHERE id = ?", roomId);
		database.update("DELETE FROM users WHERE id IN (?, ?)", hostId, userId);
	}

	@Test
	void storesAcceptedChatsAndAdvancesTheCursorInOneBatch() {
		String first = UUID.randomUUID().toString();
		accept(first, "첫 채팅");
		accept(UUID.randomUUID().toString(), "   ");

		assertThat(persister.persistNext(roomId)).isEqualTo(BatchResult.PERSISTED);

		var rows = database.queryForList("""
			SELECT chat_seq, user_id, content, client_msg_id, received_at FROM chat_messages
			WHERE chat_room_id = ? ORDER BY chat_seq
			""", roomId);
		assertThat(rows).hasSize(2);
		assertThat(rows.get(0)).containsEntry("chat_seq", 1L).containsEntry("user_id", userId)
			.containsEntry("content", "첫 채팅").containsEntry("client_msg_id", first);
		assertThat(rows.get(1)).containsEntry("content", "   ");
		var acceptedAt = ((java.sql.Timestamp)rows.get(0).get("received_at")).toInstant();
		// 접수 시각은 Redis(컨테이너) 시계라 테스트 JVM 시계와 조금 어긋날 수 있다.
		assertThat(acceptedAt).isBetween(Instant.now().minusSeconds(60), Instant.now().plusSeconds(5));
		assertThat(cursors.findLast(roomId)).contains(lastStreamId());
		assertThat(handler.batches).singleElement().satisfies(chats -> assertThat(chats)
			.extracting(PersistedChat::seq).containsExactly(1L, 2L));
		assertThat(persister.persistNext(roomId)).isEqualTo(BatchResult.IDLE);
	}

	@Test
	void continuesFromTheCursorAcrossBatches() {
		for (int i = 0; i < 4; i++) {
			accept(UUID.randomUUID().toString(), "채팅 " + i);
		}

		assertThat(persister.persistNext(roomId)).isEqualTo(BatchResult.PERSISTED);
		assertThat(countChats()).isEqualTo(3);
		assertThat(persister.persistNext(roomId)).isEqualTo(BatchResult.PERSISTED);
		assertThat(countChats()).isEqualTo(4);
		assertThat(persister.persistNext(roomId)).isEqualTo(BatchResult.IDLE);
	}

	@Test
	void storesResentChatOnceAndHandsOnlyNewRowsToTheHandler() {
		String resent = UUID.randomUUID().toString();
		accept(resent, "다시 보낸 채팅");
		accept(resent, "다시 보낸 채팅");

		assertThat(persister.persistNext(roomId)).isEqualTo(BatchResult.PERSISTED);

		assertThat(countChats()).isEqualTo(1);
		assertThat(handler.batches).singleElement().satisfies(chats -> assertThat(chats).hasSize(1));
		assertThat(cursors.findLast(roomId)).contains(lastStreamId());
		// 재전송은 순번 2로 들어왔지만 행이 없다. 저장 완료 판정은 건너뛴 순번까지 처리했다고 알려 준다.
		assertThat(database.queryForObject("SELECT count(*) FROM chat_messages WHERE chat_room_id = ? AND chat_seq = 2",
			Integer.class, roomId)).isZero();
		assertThat(progress.isPersisted(roomId, 2)).isTrue();
		assertThat(progress.isPersisted(roomId, 3)).isFalse();
	}

	@Test
	void reportsProgressOnlyAfterTheBatchCommits() {
		accept(UUID.randomUUID().toString(), "저장 전");
		assertThat(progress.isPersisted(roomId, 1)).isFalse();
		handler.behavior = chats -> {
			throw new IllegalStateException("롤백");
		};
		assertThatThrownBy(() -> persister.persistNext(roomId)).isInstanceOf(IllegalStateException.class);
		assertThat(progress.isPersisted(roomId, 1)).isFalse();

		handler.behavior = RecordingHandler.ACCEPT;
		persister.persistNext(roomId);
		assertThat(progress.isPersisted(roomId, 1)).isTrue();
	}

	@Test
	void rollsBackChatsAndCursorWhenTheHandlerFails() {
		accept(UUID.randomUUID().toString(), "판정 실패");
		handler.behavior = chats -> {
			throw new IllegalStateException("판정 실패");
		};

		assertThatThrownBy(() -> persister.persistNext(roomId)).isInstanceOf(IllegalStateException.class);
		assertThat(countChats()).isZero();
		assertThat(cursors.findLast(roomId)).contains(RoomCursorRepository.START);

		handler.behavior = RecordingHandler.ACCEPT;
		assertThat(persister.persistNext(roomId)).isEqualTo(BatchResult.PERSISTED);
		assertThat(countChats()).isEqualTo(1);
	}

	@Test
	void onlyOneOfTwoConcurrentWorkersCommitsTheSameBatch() throws Exception {
		accept(UUID.randomUUID().toString(), "동시 처리");
		var firstInside = new CountDownLatch(1);
		var release = new CountDownLatch(1);
		handler.behavior = chats -> {
			firstInside.countDown();
			await(release);
		};
		List<BatchResult> results = new CopyOnWriteArrayList<>();
		try (var executor = Executors.newFixedThreadPool(2)) {
			var first = executor.submit(() -> results.add(persister.persistNext(roomId)));
			assertThat(firstInside.await(10, TimeUnit.SECONDS)).isTrue();
			handler.behavior = RecordingHandler.ACCEPT;
			var second = executor.submit(() -> results.add(persister.persistNext(roomId)));
			// 두 번째 Worker가 같은 커서 행의 잠금을 기다리는 것을 확인한 뒤 첫 번째를 커밋한다.
			waitForCursorLockWaiter();
			release.countDown();
			first.get(10, TimeUnit.SECONDS);
			second.get(10, TimeUnit.SECONDS);
		}

		assertThat(results).containsExactlyInAnyOrder(BatchResult.PERSISTED, BatchResult.FENCED);
		assertThat(countChats()).isEqualTo(1);
		assertThat(handler.batches).hasSize(1);
	}

	@Test
	void surfacesSequenceConflictWithoutMovingTheCursor() {
		database.update("""
			INSERT INTO chat_messages (chat_room_id, chat_seq, user_id, content, client_msg_id, received_at)
			VALUES (?, 1, ?, '이미 있는 순번', 'other-client', ?)
			""", roomId, userId, OffsetDateTime.now());
		accept(UUID.randomUUID().toString(), "충돌");

		assertThatThrownBy(() -> persister.persistNext(roomId)).isInstanceOf(DataIntegrityViolationException.class);
		assertThat(cursors.findLast(roomId)).contains(RoomCursorRepository.START);
	}

	@Test
	void reportsLockWaitTimeoutAsRetryableWithoutMovingTheCursor() throws Exception {
		accept(UUID.randomUUID().toString(), "잠금 대기");
		var locked = new CountDownLatch(1);
		var release = new CountDownLatch(1);
		try (var other = Executors.newSingleThreadExecutor()) {
			// 다른 트랜잭션이 커서 행을 lock_timeout(2초)보다 오래 잡고 있게 한다.
			var holder = other.submit(() -> transactions.executeWithoutResult(status -> {
				database.queryForObject("SELECT chat_room_id FROM room_cursor WHERE chat_room_id = ? FOR UPDATE",
					Long.class, roomId);
				locked.countDown();
				await(release);
			}));
			assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();

			assertThatThrownBy(() -> persister.persistNext(roomId))
				.satisfies(failure -> assertThat(BatchFailures.isRetryable(failure)).as("55P03 잠금 대기 초과").isTrue());
			release.countDown();
			holder.get(10, TimeUnit.SECONDS);
		}
		assertThat(cursors.findLast(roomId)).contains(RoomCursorRepository.START);
		assertThat(persister.persistNext(roomId)).isEqualTo(BatchResult.PERSISTED);
	}

	@Test
	void rejectsRecordThatCannotBeStored() {
		redis.opsForStream().add(ChatKeys.chat(roomId), Map.of("seq", "1", "userId", "x"));

		assertThatThrownBy(() -> persister.persistNext(roomId)).isInstanceOf(InvalidChatRecordException.class);
		assertThat(cursors.findLast(roomId)).contains(RoomCursorRepository.START);
	}

	private void accept(String clientMsgId, String text) {
		List<?> result = redis.execute(accept, List.of(ChatKeys.seq(roomId), ChatKeys.chat(roomId),
			ChatKeys.ended(roomId)), Long.toString(userId), "참여자", text, clientMsgId);
		assertThat(result).first().isEqualTo("OK");
	}

	private String lastStreamId() {
		return redis.opsForStream().reverseRange(ChatKeys.chat(roomId), org.springframework.data.domain.Range
			.unbounded(), org.springframework.data.redis.connection.Limit.limit().count(1)).getFirst().getId()
			.getValue();
	}

	private void waitForCursorLockWaiter() throws InterruptedException {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
		while (database.queryForObject("""
			SELECT count(*) FROM pg_stat_activity
			WHERE wait_event_type = 'Lock' AND query LIKE 'UPDATE room_cursor%'
			""", Integer.class) == 0) {
			assertThat(System.nanoTime()).as("커서 잠금 대기").isLessThan(deadline);
			Thread.sleep(20);
		}
	}

	private int countChats() {
		return database.queryForObject("SELECT count(*) FROM chat_messages WHERE chat_room_id = ?", Integer.class,
			roomId);
	}

	private long insertUser(String name) {
		return database.queryForObject("""
			INSERT INTO users (provider, provider_subject, nickname) VALUES ('google', ?, ?) RETURNING id
			""", Long.class, name + "-" + System.nanoTime(), name);
	}

	private static void await(CountDownLatch latch) {
		try {
			assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(ex);
		}
	}

	@TestConfiguration
	static class HandlerConfiguration {
		@Bean
		RecordingHandler recordingHandler() {
			return new RecordingHandler();
		}
	}

	/**
	 * 판정 자리(PRIZE-07)에 들어갈 처리기 대신 호출 내용을 기록하고, 테스트마다 동작을 바꾼다.
	 */
	static class RecordingHandler implements PersistedChatHandler {
		/** 기본 동작: 저장된 채팅만 넘어오는지 확인한다. */
		static final Consumer<List<PersistedChat>> ACCEPT = chats -> assertThat(chats).isNotEmpty();

		final List<List<PersistedChat>> batches = new CopyOnWriteArrayList<>();
		volatile Consumer<List<PersistedChat>> behavior = ACCEPT;

		void reset() {
			batches.clear();
			behavior = ACCEPT;
		}

		@Override
		public void onPersisted(long roomId, List<PersistedChat> chats) {
			behavior.accept(chats);
			batches.add(new ArrayList<>(chats));
		}
	}
}
