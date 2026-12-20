package com.team12.platform.persist;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import com.team12.platform.chat.lua.ChatKeys;

import io.micrometer.core.instrument.MeterRegistry;

/**
 * 채팅 Stream 안전 정리(CHAT-10)를 실제 Redis·PostgreSQL로 검증한다. 오래된 채팅은 Stream ID를 직접 지정해 만든다.
 */
@ActiveProfiles("persister")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
	"spring.flyway.enabled=true", "spring.data.redis.database=13", "qkok.persister.enabled=false",
	"qkok.giveaway.draw.enabled=false", "qkok.stream-cleanup.interval=1h", "qkok.stream-cleanup.chat-retention=2s",
	"qkok.stream-cleanup.alert-after=50ms"
})
class ChatStreamCleanupIntegrationTest {
	private static final String GROUP = ChatStreamCleanupWorker.CLASSIFIER_GROUP;
	private static final Consumer CONSUMER = Consumer.from(GROUP, "test");

	@Autowired
	private ChatStreamCleanupWorker worker;

	@Autowired
	private JdbcTemplate database;

	@Autowired
	private StringRedisTemplate redis;

	@Autowired
	private MeterRegistry meters;

	private final List<Long> rooms = new ArrayList<>();
	private long hostId;

	@BeforeEach
	void setUp() {
		hostId = database.queryForObject("""
			INSERT INTO users (provider, provider_subject, nickname) VALUES ('google', ?, '호스트') RETURNING id
			""", Long.class, "cleanup-" + System.nanoTime());
	}

	@AfterEach
	void cleanUp() {
		for (long roomId : rooms) {
			redis.delete(List.of(ChatKeys.chat(roomId), ChatKeys.seq(roomId), ChatKeys.ended(roomId)));
			database.update("DELETE FROM room_cursor WHERE chat_room_id = ?", roomId);
			database.update("DELETE FROM chat_rooms WHERE id = ?", roomId);
		}
		database.update("DELETE FROM users WHERE id = ?", hostId);
	}

	@Test
	void trimsOnlyChatsThatPersisterAndClassifierHaveFinished() {
		long roomId = liveRoom();
		addOld(roomId, 1000, 1001, 1002, 1003, 1004, 1005);
		createGroup(roomId);
		var delivered = read(roomId, 4);
		acknowledge(roomId, delivered.subList(0, 3));
		cursor(roomId, "1004-0");

		worker.cleanUp();

		// 커서 1004, 전달 1003, 처리 대기 1003 중 가장 앞선 1003부터 남는다.
		assertThat(ids(roomId)).containsExactly("1003-0", "1004-0", "1005-0");

		acknowledge(roomId, delivered.subList(3, 4));
		acknowledge(roomId, read(roomId, 10));
		cursor(roomId, "1005-0");
		worker.cleanUp();

		assertThat(ids(roomId)).containsExactly("1005-0");
	}

	@Test
	void keepsRecentChatsForChatServersAndDoesNotTrimWithoutTheClassifierGroup() {
		long recentRoom = liveRoom();
		String first = redis.opsForStream().add(StreamRecords.string(Map.of("seq", "1")).withStreamKey(
			ChatKeys.chat(recentRoom))).getValue();
		String second = redis.opsForStream().add(StreamRecords.string(Map.of("seq", "2")).withStreamKey(
			ChatKeys.chat(recentRoom))).getValue();
		createGroup(recentRoom);
		acknowledge(recentRoom, read(recentRoom, 10));
		cursor(recentRoom, second);
		long noGroupRoom = liveRoom();
		addOld(noGroupRoom, 1000, 1001);
		cursor(noGroupRoom, "1001-0");

		worker.cleanUp();

		// 접수 2초가 지나지 않은 채팅은 저장·분류가 끝났어도 남긴다.
		assertThat(ids(recentRoom)).containsExactly(first, second);
		assertThat(ids(noGroupRoom)).containsExactly("1000-0", "1001-0");
	}

	@Test
	void deletesAnEndedRoomStreamOnlyAfterEveryConsumerReachedTheBoundary() {
		long roomId = endedRoom("1002-0");
		addOld(roomId, 1000, 1001, 1002);
		redis.opsForValue().set(ChatKeys.seq(roomId), "3");
		redis.opsForValue().set(ChatKeys.ended(roomId), "1");
		createGroup(roomId);
		cursor(roomId, "1001-0");
		var state = state(roomId);

		assertThat(worker.cleanUp(state)).isEqualTo("WAIT_PERSIST");
		cursor(roomId, "1002-0");
		assertThat(worker.cleanUp(state(roomId))).isEqualTo("WAIT_CLASSIFIER");
		var delivered = read(roomId, 10);
		assertThat(worker.cleanUp(state(roomId))).as("처리 대기 채팅이 남음").isEqualTo("WAIT_CLASSIFIER");
		assertThat(redis.hasKey(ChatKeys.chat(roomId))).isTrue();
		acknowledge(roomId, delivered);

		assertThat(worker.cleanUp(state(roomId))).isEqualTo("DELETED");

		assertThat(redis.hasKey(ChatKeys.chat(roomId))).isFalse();
		assertThat(redis.getExpire(ChatKeys.seq(roomId))).isBetween(Duration.ofDays(7).toSeconds() - 60,
			Duration.ofDays(7).toSeconds());
		assertThat(redis.getExpire(ChatKeys.ended(roomId))).isPositive();
		assertThat(redis.opsForValue().get(ChatKeys.seq(roomId))).isEqualTo("3");
	}

	@Test
	void waitsForChatServersAfterARecentEndAndExpiresKeysOfRoomsWithoutChats() {
		long recent = endedRoom("0-0");
		String last = redis.opsForStream().add(StreamRecords.string(Map.of("seq", "1")).withStreamKey(
			ChatKeys.chat(recent))).getValue();
		database.update("UPDATE chat_rooms SET end_stream_id = ? WHERE id = ?", last, recent);
		redis.opsForValue().set(ChatKeys.ended(recent), "1");
		createGroup(recent);
		acknowledge(recent, read(recent, 10));
		cursor(recent, last);
		long silent = endedRoom("0-0");
		redis.opsForValue().set(ChatKeys.ended(silent), "1");

		worker.cleanUp();

		assertThat(worker.cleanUp(state(recent))).isEqualTo("WAIT_BROADCAST");
		assertThat(redis.hasKey(ChatKeys.chat(recent))).isTrue();
		assertThat(redis.getExpire(ChatKeys.ended(silent))).isPositive();
		assertThat(worker.cleanUp(state(silent))).isEqualTo("EXPIRED");
	}

	@Test
	void doesNotExpireKeysWhenTheStreamWasLostBeforeThePersisterReachedTheBoundary() {
		long roomId = endedRoom("1002-0");
		redis.opsForValue().set(ChatKeys.seq(roomId), "3");
		redis.opsForValue().set(ChatKeys.ended(roomId), "1");
		cursor(roomId, "1001-0");
		double before = alerts();

		assertThat(worker.cleanUp(state(roomId))).isEqualTo("WAIT_PERSIST_LOST");

		assertThat(redis.getExpire(ChatKeys.ended(roomId))).isEqualTo(-1);
		assertThat(redis.getExpire(ChatKeys.seq(roomId))).isEqualTo(-1);
		// 유실은 바로 경보를 낸다.
		assertThat(alerts()).isEqualTo(before + 1);

		cursor(roomId, "1002-0");
		assertThat(worker.cleanUp(state(roomId))).isEqualTo("EXPIRED");
	}

	@Test
	void holdsAndAlertsEndedRoomsWithoutABoundaryOrAnEndFlag() throws InterruptedException {
		long noBoundary = endedRoom(null);
		addOld(noBoundary, 1000, 1001);
		createGroup(noBoundary);
		acknowledge(noBoundary, read(noBoundary, 10));
		cursor(noBoundary, "1000-0");
		long noFlag = endedRoom("1001-0");
		addOld(noFlag, 1000, 1001);
		createGroup(noFlag);
		acknowledge(noFlag, read(noFlag, 10));
		cursor(noFlag, "1001-0");
		double before = alerts();

		assertThat(worker.cleanUp(state(noBoundary))).isEqualTo("WAIT_END_BOUNDARY");
		assertThat(worker.cleanUp(state(noFlag))).isEqualTo("WAIT_END_FLAG");
		Thread.sleep(80);
		worker.cleanUp(state(noBoundary));
		worker.cleanUp(state(noFlag));

		// 저장·분류가 끝난 앞부분만 줄이고 Stream은 지우지 않는다.
		assertThat(ids(noBoundary)).containsExactly("1000-0", "1001-0");
		assertThat(ids(noFlag)).containsExactly("1000-0", "1001-0");
		assertThat(alerts()).isEqualTo(before + 2);
	}

	private double alerts() {
		return meters.get(ChatStreamCleanupWorker.ALERTS).counter().count();
	}

	private long liveRoom() {
		long id = database.queryForObject("""
			INSERT INTO chat_rooms (host_id, title, join_code, status, started_at) VALUES (?, '행사', ?, 'LIVE', now())
			RETURNING id
			""", Long.class, hostId, "C" + System.nanoTime());
		rooms.add(id);
		return id;
	}

	private long endedRoom(String endStreamId) {
		long id = database.queryForObject("""
			INSERT INTO chat_rooms (host_id, title, join_code, status, started_at, ended_at, end_stream_id)
			VALUES (?, '행사', ?, 'ENDED', now() - interval '1 hour', now(), ?) RETURNING id
			""", Long.class, hostId, "E" + System.nanoTime(), endStreamId);
		rooms.add(id);
		return id;
	}

	private ChatStreamCleanupRepository.RoomState state(long roomId) {
		return database.queryForObject("""
			SELECT r.status, r.end_stream_id, coalesce(c.last_stream_id, '0-0') AS cursor
			FROM chat_rooms r LEFT JOIN room_cursor c ON c.chat_room_id = r.id WHERE r.id = ?
			""", (rs, row) -> new ChatStreamCleanupRepository.RoomState(roomId, rs.getString("status"),
			rs.getString("end_stream_id"), rs.getString("cursor")), roomId);
	}

	private void addOld(long roomId, long... millis) {
		for (long ms : millis) {
			redis.opsForStream().add(StreamRecords.string(Map.of("seq", Long.toString(ms))).withStreamKey(
				ChatKeys.chat(roomId)).withId(RecordId.of(ms + "-0")));
		}
	}

	private void createGroup(long roomId) {
		redis.opsForStream().createGroup(ChatKeys.chat(roomId), ReadOffset.from("0-0"), GROUP);
	}

	private List<RecordId> read(long roomId, int count) {
		var records = redis.<String, String>opsForStream().read(CONSUMER, StreamReadOptions.empty().count(count),
			StreamOffset.create(ChatKeys.chat(roomId), ReadOffset.lastConsumed()));
		return records == null ? List.of() : records.stream().map(record -> record.getId()).toList();
	}

	private void acknowledge(long roomId, List<RecordId> ids) {
		if (!ids.isEmpty()) {
			redis.opsForStream().acknowledge(ChatKeys.chat(roomId), GROUP, ids.toArray(RecordId[]::new));
		}
	}

	private void cursor(long roomId, String streamId) {
		database.update("""
			INSERT INTO room_cursor (chat_room_id, last_stream_id) VALUES (?, ?)
			ON CONFLICT (chat_room_id) DO UPDATE SET last_stream_id = excluded.last_stream_id
			""", roomId, streamId);
	}

	private List<String> ids(long roomId) {
		return redis.opsForStream().range(ChatKeys.chat(roomId), Range.unbounded()).stream()
			.map(record -> record.getId().getValue()).toList();
	}
}
