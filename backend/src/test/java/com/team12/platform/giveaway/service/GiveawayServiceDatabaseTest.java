package com.team12.platform.giveaway.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import com.team12.platform.common.exception.ApiException;

/**
 * 실제 PostgreSQL의 부분 UNIQUE 인덱스와 행사 잠금으로 선착순 준비(PRIZE-01)와 랜덤 생성(PRIZE-03)을 검증한다.
 */
@ActiveProfiles("api")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = "FLYWAY_ENABLED=true")
class GiveawayServiceDatabaseTest {
	@Autowired
	private GiveawayService service;

	@Autowired
	private JdbcTemplate database;

	private final List<Long> users = new ArrayList<>();
	private final List<Long> rooms = new ArrayList<>();
	private long hostId;
	private long roomId;

	@BeforeEach
	void setUp() {
		hostId = insertUser("host");
		roomId = insertRoom(hostId, "LIVE");
	}

	@AfterEach
	void cleanUp() {
		for (long room : rooms) {
			database.update("DELETE FROM giveaways WHERE chat_room_id = ?", room);
			database.update("DELETE FROM chat_rooms WHERE id = ?", room);
		}
		users.forEach(id -> database.update("DELETE FROM users WHERE id = ?", id));
	}

	@Test
	void preparesScheduledFirstComeWithoutOpeningTime() {
		var prepared = service.prepare(hostId, roomId, "FIRST_COME", "  아메리카노  ", 5);

		assertThat(prepared.status()).isEqualTo("SCHEDULED");
		Map<String, Object> row = database.queryForMap("""
			SELECT chat_room_id, type, prize_name, capacity, winner_count, status, opens_at, cutoff_seq
			FROM giveaways WHERE id = ?
			""", prepared.id());
		assertThat(row).containsEntry("chat_room_id", roomId).containsEntry("type", "FIRST_COME")
			.containsEntry("prize_name", "아메리카노").containsEntry("capacity", 5).containsEntry("winner_count", 0)
			.containsEntry("status", "SCHEDULED").containsEntry("opens_at", null).containsEntry("cutoff_seq", null);
	}

	@Test
	void acceptsPrizeNameUpToOneHundredCharacters() {
		assertThat(service.prepare(hostId, roomId, "FIRST_COME", "가".repeat(100), 1).id()).isPositive();
	}

	@ParameterizedTest
	@CsvSource(nullValues = "NULL", value = {
		"LOTTERY, 커피, 1, type",
		"NULL, 커피, 1, type",
		"RANDOM, '   ', 1, prizeName",
		"RANDOM, 커피, 0, capacity",
		"FIRST_COME, '   ', 1, prizeName",
		"FIRST_COME, NULL, 1, prizeName",
		"FIRST_COME, 커피, 0, capacity",
		"FIRST_COME, 커피, -3, capacity",
		"FIRST_COME, 커피, NULL, capacity"
	})
	void rejectsInvalidInput(String type, String prizeName, Integer capacity, String field) {
		assertThatThrownBy(() -> service.prepare(hostId, roomId, type, prizeName, capacity))
			.isInstanceOfSatisfying(ApiException.class, error -> {
				assertThat(error.code()).isEqualTo("VALIDATION_FAILED");
				assertThat(error.getMessage()).startsWith(field + " ");
			});
		assertThat(countGiveaways(roomId)).isZero();
	}

	@Test
	void createsOpenRandomGiveawayWithoutCutoff() {
		var created = service.prepare(hostId, roomId, "RANDOM", "  추첨 선물  ", 3);

		assertThat(created.status()).isEqualTo("OPEN");
		Map<String, Object> row = database.queryForMap("""
			SELECT type, prize_name, capacity, winner_count, status, opens_at, cutoff_seq
			FROM giveaways WHERE id = ?
			""", created.id());
		assertThat(row).containsEntry("type", "RANDOM").containsEntry("prize_name", "추첨 선물")
			.containsEntry("capacity", 3).containsEntry("winner_count", 0).containsEntry("status", "OPEN")
			.containsEntry("opens_at", null).containsEntry("cutoff_seq", null);
	}

	@Test
	void allowsSeveralRandomGiveawaysAlongsideAnActiveFirstCome() {
		service.prepare(hostId, roomId, "FIRST_COME", "선착순", 1);

		var first = service.prepare(hostId, roomId, "RANDOM", "랜덤 1", 1);
		var second = service.prepare(hostId, roomId, "RANDOM", "랜덤 2", 2);

		assertThat(first.id()).isNotEqualTo(second.id());
		assertThat(countGiveaways(roomId)).isEqualTo(3);
		assertError(() -> service.prepare(hostId, roomId, "FIRST_COME", "두 번째 선착순", 1),
			"ACTIVE_FIRST_COME_EXISTS");
	}

	@Test
	void appliesSameHostAndEventChecksToRandom() {
		long other = insertUser("participant");
		assertError(() -> service.prepare(other, roomId, "RANDOM", "랜덤", 1), "FORBIDDEN");
		assertError(() -> service.prepare(hostId, Long.MAX_VALUE, "RANDOM", "랜덤", 1), "NOT_FOUND");
		assertError(() -> service.prepare(hostId, insertRoom(hostId, "ENDED"), "RANDOM", "랜덤", 1), "INVALID_STATE");
		assertThat(countGiveaways(roomId)).isZero();
	}

	@Test
	void rejectsPrizeNameOverOneHundredCharacters() {
		assertError(() -> service.prepare(hostId, roomId, "FIRST_COME", "가".repeat(101), 1), "VALIDATION_FAILED");
	}

	@Test
	void rejectsNonHostMissingEventAndEventNotLive() {
		long other = insertUser("participant");
		assertError(() -> service.prepare(other, roomId, "FIRST_COME", "커피", 1), "FORBIDDEN");
		assertError(() -> service.prepare(hostId, Long.MAX_VALUE, "FIRST_COME", "커피", 1), "NOT_FOUND");
		assertError(() -> service.prepare(hostId, insertRoom(hostId, "SCHEDULED"), "FIRST_COME", "커피", 1),
			"INVALID_STATE");
		assertError(() -> service.prepare(hostId, insertRoom(hostId, "ENDED"), "FIRST_COME", "커피", 1),
			"INVALID_STATE");
		assertThat(countGiveaways(roomId)).isZero();
	}

	@Test
	void allowsOnlyOneScheduledOrOpenFirstComePerEvent() {
		service.prepare(hostId, roomId, "FIRST_COME", "커피", 1);
		assertError(() -> service.prepare(hostId, roomId, "FIRST_COME", "케이크", 1), "ACTIVE_FIRST_COME_EXISTS");

		database.update("UPDATE giveaways SET status = 'OPEN', opens_at = now() WHERE chat_room_id = ?", roomId);
		assertError(() -> service.prepare(hostId, roomId, "FIRST_COME", "케이크", 1), "ACTIVE_FIRST_COME_EXISTS");
		assertThat(countGiveaways(roomId)).isOne();

		long otherRoom = insertRoom(hostId, "LIVE");
		assertThat(service.prepare(hostId, otherRoom, "FIRST_COME", "다른 행사", 1).id()).isPositive();
	}

	@Test
	void finishedFirstComeAndRandomGiveawaysDoNotBlockANewOne() {
		database.update("""
			INSERT INTO giveaways (chat_room_id, type, prize_name, capacity, status, opens_at)
			VALUES (?, 'FIRST_COME', '마감', 1, 'CLOSED', now()), (?, 'FIRST_COME', '취소', 1, 'CANCELLED', NULL)
			""", roomId, roomId);
		database.update("""
			INSERT INTO giveaways (chat_room_id, type, prize_name, capacity, status)
			VALUES (?, 'RANDOM', '랜덤', 1, 'OPEN')
			""", roomId);

		assertThat(service.prepare(hostId, roomId, "FIRST_COME", "새 선착순", 1).status()).isEqualTo("SCHEDULED");
	}

	@Test
	void concurrentRequestsCreateOnlyOneFirstCome() throws Exception {
		var ready = new CountDownLatch(1);
		Callable<String> prepare = () -> {
			ready.await();
			try {
				return service.prepare(hostId, roomId, "FIRST_COME", "동시", 1).status();
			} catch (ApiException error) {
				return error.code();
			}
		};
		List<Future<String>> results = new ArrayList<>();
		try (var executor = Executors.newFixedThreadPool(4)) {
			for (int i = 0; i < 4; i++) {
				results.add(executor.submit(prepare));
			}
			ready.countDown();
			var outcomes = new ArrayList<String>();
			for (var result : results) {
				outcomes.add(result.get());
			}
			assertThat(outcomes).containsOnlyOnce("SCHEDULED")
				.filteredOn(outcome -> !"SCHEDULED".equals(outcome)).containsOnly("ACTIVE_FIRST_COME_EXISTS");
		}
		assertThat(countGiveaways(roomId)).isOne();
	}

	private int countGiveaways(long room) {
		return database.queryForObject("SELECT count(*) FROM giveaways WHERE chat_room_id = ?", Integer.class, room);
	}

	private long insertRoom(long host, String status) {
		String startedAt = "SCHEDULED".equals(status) ? "NULL" : "now()";
		String endedAt = "ENDED".equals(status) ? "now()" : "NULL";
		long id = database.queryForObject("""
			INSERT INTO chat_rooms (host_id, title, join_code, status, started_at, ended_at)
			VALUES (?, '행사', ?, ?, %s, %s) RETURNING id
			""".formatted(startedAt, endedAt), Long.class, host, "G" + System.nanoTime(), status);
		rooms.add(id);
		return id;
	}

	private long insertUser(String name) {
		long id = database.queryForObject("""
			INSERT INTO users (provider, provider_subject, nickname) VALUES ('google', ?, ?) RETURNING id
			""", Long.class, name + "-" + System.nanoTime(), name);
		users.add(id);
		return id;
	}

	private static void assertError(ThrowingCallable call, String code) {
		assertThatThrownBy(call)
			.isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo(code));
	}
}
