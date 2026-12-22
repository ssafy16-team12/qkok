package com.team12.platform.room.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.OffsetDateTime;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.team12.platform.room.service.RoomStartException.Reason;
import com.team12.platform.room.service.RoomStartService.StartedRoom;

@ActiveProfiles("api")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = "FLYWAY_ENABLED=false")
class RoomStartDatabaseTest {
	private static final String SCHEMA = "room_start_" + UUID.randomUUID().toString().replace("-", "");

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private RoomCreationService creation;

	@Autowired
	private RoomStartService rooms;

	private long host;
	private long room;

	@DynamicPropertySource
	static void configureSchema(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.hikari.schema", () -> SCHEMA);
	}

	@BeforeAll
	static void createSchema(
		@Autowired
		JdbcTemplate jdbc,
		@Autowired
		DataSource source) {
		jdbc.execute("CREATE SCHEMA " + SCHEMA);
		new ResourceDatabasePopulator(new ClassPathResource("db/migration/V2__create_core_schema.sql"),
			new ClassPathResource("db/migration/V17__add_user_withdrawal.sql")).execute(source);
	}

	@AfterAll
	static void dropSchema(
		@Autowired
		JdbcTemplate jdbc) {
		jdbc.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
	}

	@BeforeEach
	void setUp() {
		host = insertUser();
		room = creation.create(host, "큐콕 행사").id();
	}

	@Test
	void recordsTheDatabaseTimeWhenTheHostStartsTheRoom() {
		var before = jdbc.queryForObject("SELECT clock_timestamp()", OffsetDateTime.class);

		var started = rooms.start(room, host);

		var after = jdbc.queryForObject("SELECT clock_timestamp()", OffsetDateTime.class);
		assertThat(started.id()).isEqualTo(room);
		assertThat(started.status()).isEqualTo("LIVE");
		assertThat(started.startedAt()).isBetween(before, after);
		assertThat(status()).isEqualTo("LIVE");
		assertThat(storedStartTime()).isEqualTo(started.startedAt());
	}

	@Test
	void keepsTheOriginalTimeForAnAlreadyLiveRoom() {
		var firstStart = OffsetDateTime.parse("2026-12-18T06:15:30Z");
		jdbc.update("UPDATE chat_rooms SET status = 'LIVE', started_at = ? WHERE id = ?", firstStart, room);

		assertThat(rooms.start(room, host)).isEqualTo(new StartedRoom(room, "LIVE", firstStart));
		assertThat(storedStartTime()).isEqualTo(firstStart);
	}

	@Test
	void returnsTheSameStartTimeForConcurrentHostRequests() throws Exception {
		var start = new CountDownLatch(1);
		try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
			var first = workers.submit(() -> {
				start.await();
				return rooms.start(room, host);
			});
			var repeated = workers.submit(() -> {
				start.await();
				return rooms.start(room, host);
			});
			start.countDown();

			var result = first.get(10, TimeUnit.SECONDS);
			assertThat(result.status()).isEqualTo("LIVE");
			assertThat(result.startedAt()).isNotNull();
			assertThat(repeated.get(10, TimeUnit.SECONDS)).isEqualTo(result);
			assertThat(storedStartTime()).isEqualTo(result.startedAt());
		}
	}

	@Test
	void rejectsAnotherUserEvenIfTheyHaveJoined() {
		long attendee = insertUser();
		jdbc.update("INSERT INTO chat_room_participants (chat_room_id, user_id) VALUES (?, ?)", room, attendee);

		assertThatThrownBy(() -> rooms.start(room, attendee))
			.isInstanceOfSatisfying(RoomStartException.class,
				exception -> assertThat(exception.reason()).isEqualTo(Reason.NOT_HOST));
		assertThat(status()).isEqualTo("SCHEDULED");
		assertThat(storedStartTime()).isNull();
	}

	@Test
	void rejectsAnEndedRoomAndPreservesItsOriginalStartTime() {
		var originalStart = rooms.start(room, host).startedAt();
		jdbc.update("UPDATE chat_rooms SET status = 'ENDED', ended_at = clock_timestamp() WHERE id = ?", room);

		assertThatThrownBy(() -> rooms.start(room, host))
			.isInstanceOfSatisfying(RoomStartException.class,
				exception -> assertThat(exception.reason()).isEqualTo(Reason.ROOM_ENDED));
		assertThat(status()).isEqualTo("ENDED");
		assertThat(storedStartTime()).isEqualTo(originalStart);
	}

	@Test
	void reportsAMissingRoom() {
		assertThatThrownBy(() -> rooms.start(Long.MAX_VALUE, host))
			.isInstanceOfSatisfying(RoomStartException.class,
				exception -> assertThat(exception.reason()).isEqualTo(Reason.ROOM_NOT_FOUND));
	}

	@Test
	void leavesTheTimestampOfAnExistingLiveRoomWithoutAStartTimeUnset() {
		jdbc.update("UPDATE chat_rooms SET status = 'LIVE' WHERE id = ?", room);

		assertThat(rooms.start(room, host)).isEqualTo(new StartedRoom(room, "LIVE", null));
		assertThat(storedStartTime()).isNull();
	}

	private String status() {
		return jdbc.queryForObject("SELECT status FROM chat_rooms WHERE id = ?", String.class, room);
	}

	private OffsetDateTime storedStartTime() {
		return jdbc.queryForObject("SELECT started_at FROM chat_rooms WHERE id = ?", OffsetDateTime.class, room);
	}

	private long insertUser() {
		return jdbc.queryForObject("""
			INSERT INTO users (provider, provider_subject, nickname)
			VALUES ('google', ?, '테스트 사용자') RETURNING id
			""", Long.class, UUID.randomUUID().toString());
	}
}
