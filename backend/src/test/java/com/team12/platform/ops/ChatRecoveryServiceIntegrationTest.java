package com.team12.platform.ops;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import com.team12.platform.chat.lua.ChatKeys;
import com.team12.platform.persist.PersisterLease;

/**
 * Redis 기계 장애 런북의 채팅 단계(OPS-02, SPEC 10.1 2~7·10단계)를 실제 PostgreSQL·Redis로 검증한다. AOF가 마지막 채팅
 * 일부를 잃은 상황(Redis 순번과 Stream이 DB에 저장된 것보다 뒤처짐)을 만들고 복구한다.
 */
@ActiveProfiles("redis-recovery")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
	"spring.flyway.enabled=true", "spring.data.redis.database=12", "qkok.redis-recovery.runner.enabled=false"
})
class ChatRecoveryServiceIntegrationTest {
	@Autowired
	private ChatRecoveryService recovery;

	@Autowired
	private JdbcTemplate database;

	@Autowired
	private StringRedisTemplate redis;

	@SuppressWarnings("rawtypes")
	private final RedisScript<List> accept = RedisScript.of(new ClassPathResource("lua/accept_chat.lua"), List.class);
	private final List<Long> users = new ArrayList<>();
	private long userId;
	private long roomId;

	@BeforeEach
	void setUp() {
		userId = insertUser();
		roomId = database.queryForObject("""
			INSERT INTO chat_rooms (host_id, title, join_code, status, started_at) VALUES (?, '행사', ?, 'LIVE', now())
			RETURNING id
			""", Long.class, userId, "R" + System.nanoTime());
	}

	@AfterEach
	void cleanUp() {
		redis.delete(List.of(ChatKeys.chat(roomId), ChatKeys.seq(roomId), ChatKeys.ended(roomId),
			ChatKeys.paused(roomId), ChatKeys.rateLimit(roomId, userId), PersisterLease.key(roomId)));
		database.update("DELETE FROM chat_messages WHERE chat_room_id = ?", roomId);
		database.update("DELETE FROM room_cursor WHERE chat_room_id = ?", roomId);
		database.update("DELETE FROM chat_rooms WHERE id = ?", roomId);
		users.forEach(id -> database.update("DELETE FROM users WHERE id = ?", id));
	}

	@Test
	void restoresSequenceAndStreamPositionAboveWhatTheDatabaseAlreadyStored() {
		for (int i = 0; i < 5; i++) {
			assertThat(accept()).first().isEqualTo("OK");
		}
		String lastStored = storeEverythingAndMoveTheCursor();
		// AOF가 마지막 3건을 잃었다: Stream은 처음 2건만, 순번은 2다.
		var kept = redis.opsForStream().range(ChatKeys.chat(roomId), Range.unbounded()).subList(0, 2);
		redis.delete(ChatKeys.chat(roomId));
		kept.forEach(record -> redis.opsForStream().add(record.withStreamKey(ChatKeys.chat(roomId))));
		redis.opsForValue().set(ChatKeys.seq(roomId), "2");

		assertThatThrownBy(() -> recovery.restoreSeq(roomId, 1_000)).isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("pause-room");

		assertThat(recovery.pauseRoom(roomId)).isEqualTo(new ChatRecoveryService.Change("pause-room", "accepting",
			"paused"));
		String rateBefore = redis.opsForValue().get(ChatKeys.rateLimit(roomId, userId));
		assertThat(accept()).first().isEqualTo("PAUSED");
		// 정지 중 요청은 순번·Stream·도배 횟수를 바꾸지 않는다.
		assertThat(redis.opsForValue().get(ChatKeys.seq(roomId))).isEqualTo("2");
		assertThat(redis.opsForStream().size(ChatKeys.chat(roomId))).isEqualTo(2);
		assertThat(redis.opsForValue().get(ChatKeys.rateLimit(roomId, userId))).isEqualTo(rateBefore).isEqualTo("5");

		assertThat(recovery.restoreSeq(roomId, 1_000)).isEqualTo(new ChatRecoveryService.Change("restore-seq", "2",
			"1005"));
		assertThat(recovery.restoreSeq(roomId, 1_000).after()).isEqualTo("1005");

		var moved = recovery.restoreStreamId(roomId);
		assertThat(moved.before()).startsWith("MOVED ");
		assertThat(moved.after()).isEqualTo(lastStored);
		assertThat(recovery.restoreStreamId(roomId).before()).isEqualTo("KEPT " + lastStored);

		assertThat(recovery.resumeRoom(roomId).after()).isEqualTo("accepting");
		List<?> next = accept();
		assertThat(next).first().isEqualTo("OK");
		assertThat(next.get(1)).isEqualTo("1006");
		String nextId = redis.opsForStream().reverseRange(ChatKeys.chat(roomId), Range.unbounded()).getFirst().getId()
			.getValue();
		assertThat(compare(nextId, lastStored)).isPositive();
	}

	@Test
	void recreatesAMissingStreamWithTheClassifierGroupAtTheCursor() {
		accept();
		String lastStored = storeEverythingAndMoveTheCursor();
		redis.delete(ChatKeys.chat(roomId));
		recovery.pauseRoom(roomId);

		var created = recovery.restoreStreamId(roomId);

		assertThat(created.before()).startsWith("CREATED");
		assertThat(created.after()).isEqualTo(lastStored);
		assertThat(redis.opsForStream().groups(ChatKeys.chat(roomId)))
			.anySatisfy(group -> assertThat(group.groupName()).isEqualTo(ChatRecoveryService.CLASSIFIER_GROUP));
		recovery.resumeRoom(roomId);
		accept();
		String nextId = redis.opsForStream().reverseRange(ChatKeys.chat(roomId), Range.unbounded()).getFirst().getId()
			.getValue();
		assertThat(compare(nextId, lastStored)).isPositive();
	}

	@Test
	void stopsAndRestartsThePersisterThroughTheLeaseAndResumesOnlyAfterRestart() {
		redis.opsForValue().set(PersisterLease.key(roomId), "worker:token", Duration.ofSeconds(3));
		recovery.pauseRoom(roomId);

		var stopped = recovery.stopPersister(roomId, Duration.ZERO);

		assertThat(stopped.before()).isEqualTo("worker:token");
		assertThat(stopped.after()).startsWith(ChatRecoveryService.RECOVERY_LEASE_PREFIX);
		assertThat(redis.getExpire(PersisterLease.key(roomId))).isEqualTo(-1);
		assertThat(recovery.stopPersister(roomId, Duration.ZERO).after()).isEqualTo(stopped.after());
		assertThatThrownBy(() -> recovery.resumeRoom(roomId)).isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("start-persister");

		assertThat(recovery.startPersister(roomId).after()).isEqualTo("null");
		assertThat(recovery.resumeRoom(roomId).before()).isEqualTo("paused");

		// 복구 도구가 잡지 않은 Persister 임대는 지우지 않는다.
		redis.opsForValue().set(PersisterLease.key(roomId), "worker:other", Duration.ofSeconds(3));
		assertThat(recovery.startPersister(roomId).after()).isEqualTo("worker:other");
	}

	@Test
	void reportsTheValuesNeededToRecordTheLossWindow() {
		accept();
		accept();
		storeEverythingAndMoveTheCursor();
		recovery.pauseRoom(roomId);

		var snapshot = recovery.inspect(roomId);

		assertThat(snapshot.redisSeq()).isEqualTo("2");
		assertThat(snapshot.streamLastSeq()).isEqualTo(2);
		assertThat(snapshot.storedLastSeq()).isEqualTo(2);
		assertThat(snapshot.cursorChatSeq()).isEqualTo(2);
		assertThat(snapshot.cursorStreamId()).isEqualTo(snapshot.streamLastId());
		assertThat(snapshot.streamLastAcceptedAt()).hasSize(16);
		assertThat(snapshot.paused()).isTrue();
		assertThat(snapshot.ended()).isFalse();
		assertThatThrownBy(() -> recovery.inspect(Long.MAX_VALUE)).isInstanceOf(IllegalArgumentException.class);
	}

	/** Persister가 Stream 전체를 저장했다고 보고 DB 행과 커서를 만든다. */
	private String storeEverythingAndMoveTheCursor() {
		var records = redis.opsForStream().range(ChatKeys.chat(roomId), Range.unbounded());
		long lastSeq = 0;
		for (var record : records) {
			var fields = record.getValue();
			long seq = Long.parseLong(fields.get("seq").toString());
			long micros = Long.parseLong(fields.get("acceptedAt").toString());
			database.update("""
				INSERT INTO chat_messages (chat_room_id, chat_seq, user_id, content, client_msg_id, received_at)
				VALUES (?, ?, ?, ?, ?, ?)
				""", roomId, seq, userId, fields.get("text"), fields.get("clientMsgId"),
				Instant.ofEpochSecond(micros / 1_000_000, micros % 1_000_000 * 1_000).atOffset(ZoneOffset.UTC));
			lastSeq = seq;
		}
		String lastId = records.getLast().getId().getValue();
		database.update("""
			INSERT INTO room_cursor (chat_room_id, last_stream_id, last_chat_seq) VALUES (?, ?, ?)
			ON CONFLICT (chat_room_id) DO UPDATE SET last_stream_id = excluded.last_stream_id,
				last_chat_seq = excluded.last_chat_seq
			""", roomId, lastId, lastSeq);
		return lastId;
	}

	/** 접수 서비스와 같은 키 6개·인자 8개로 부른다. 복구 순번 검증을 위해 도배 한도는 1,000건/60초로 넉넉히 둔다. */
	private List<?> accept() {
		String clientMsgId = UUID.randomUUID().toString();
		return redis.execute(accept, List.of(ChatKeys.seq(roomId), ChatKeys.chat(roomId), ChatKeys.ended(roomId),
			ChatKeys.rateLimit(roomId, userId), ChatKeys.dedup(roomId, userId, clientMsgId), ChatKeys.paused(roomId)),
			Long.toString(userId), "참여자", "채팅", clientMsgId, "1000", "60000", "600000", "0");
	}

	private static int compare(String left, String right) {
		String[] leftParts = left.split("-");
		String[] rightParts = right.split("-");
		int byTime = Long.compare(Long.parseLong(leftParts[0]), Long.parseLong(rightParts[0]));
		return byTime != 0 ? byTime : Long.compare(Long.parseLong(leftParts[1]), Long.parseLong(rightParts[1]));
	}

	private long insertUser() {
		long id = database.queryForObject("""
			INSERT INTO users (provider, provider_subject, nickname) VALUES ('google', ?, '참여자') RETURNING id
			""", Long.class, "recovery-" + System.nanoTime());
		users.add(id);
		return id;
	}
}
