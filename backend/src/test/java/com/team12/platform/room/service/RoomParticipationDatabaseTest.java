package com.team12.platform.room.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.team12.platform.room.service.RoomParticipationException.Reason;
import com.team12.platform.room.service.RoomParticipationService.Role;
import com.team12.platform.room.service.RoomParticipationService.RoomVisit;

@ActiveProfiles("api")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = "FLYWAY_ENABLED=false")
class RoomParticipationDatabaseTest {
	private static final String SCHEMA = "room_participation_" + UUID.randomUUID().toString().replace("-", "");

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private RoomCreationService creation;

	@Autowired
	private RoomParticipationService participation;

	@Autowired
	private PlatformTransactionManager transactions;

	private long host;
	private long attendee;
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
		new ResourceDatabasePopulator(new ClassPathResource("db/migration/V2__create_core_schema.sql")).execute(source);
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
		attendee = insertUser();
		room = creation.create(host, "큐콕 행사").id();
	}

	@ParameterizedTest
	@ValueSource(strings = {"SCHEDULED", "LIVE"})
	void savesTheFirstParticipationAndReturnsTheCurrentRoom(String status) {
		updateStatus(status);

		assertThat(participation.join(room, attendee))
			.isEqualTo(new RoomVisit(room, "큐콕 행사", status, Role.PARTICIPANT));

		assertThat(participantCount(attendee)).isEqualTo(1);
		assertThat(participation.findJoinedRoom(room, attendee))
			.isEqualTo(new RoomVisit(room, "큐콕 행사", status, Role.PARTICIPANT));
	}

	@Test
	void restoresBothRolesAndKeepsTheFirstJoinTimeOnRevisit() {
		var hostJoinedAt = firstJoinedAt(host);
		participation.join(room, attendee);
		var attendeeJoinedAt = firstJoinedAt(attendee);
		updateStatus("ENDED");

		assertThat(participation.join(room, host)).isEqualTo(new RoomVisit(room, "큐콕 행사", "ENDED", Role.HOST));
		assertThat(participation.join(room, attendee))
			.isEqualTo(new RoomVisit(room, "큐콕 행사", "ENDED", Role.PARTICIPANT));
		assertThat(participation.findJoinedRoom(room, attendee).status()).isEqualTo("ENDED");
		assertThat(firstJoinedAt(host)).isEqualTo(hostJoinedAt);
		assertThat(firstJoinedAt(attendee)).isEqualTo(attendeeJoinedAt);
		assertThat(participantCount(host)).isEqualTo(1);
		assertThat(participantCount(attendee)).isEqualTo(1);
	}

	@Test
	void doesNotCreateNewParticipationAfterTheRoomEnds() {
		updateStatus("ENDED");

		assertThatThrownBy(() -> participation.join(room, attendee))
			.isInstanceOfSatisfying(RoomParticipationException.class,
				exception -> assertThat(exception.reason()).isEqualTo(Reason.ROOM_ENDED));
		assertThat(participantCount(attendee)).isZero();
	}

	@Test
	void doesNotExposeRoomDetailsOrCreateARecordForANonParticipant() {
		assertThatThrownBy(() -> participation.findJoinedRoom(room, attendee))
			.isInstanceOfSatisfying(RoomParticipationException.class,
				exception -> assertThat(exception.reason()).isEqualTo(Reason.NOT_JOINED));
		assertThat(participantCount(attendee)).isZero();
	}

	@Test
	void distinguishesAMissingRoomFromAnExistingRoom() {
		assertThatThrownBy(() -> participation.join(Long.MAX_VALUE, attendee))
			.isInstanceOfSatisfying(RoomParticipationException.class,
				exception -> assertThat(exception.reason()).isEqualTo(Reason.ROOM_NOT_FOUND));
		assertThatThrownBy(() -> participation.findJoinedRoom(Long.MAX_VALUE, attendee))
			.isInstanceOfSatisfying(RoomParticipationException.class,
				exception -> assertThat(exception.reason()).isEqualTo(Reason.ROOM_NOT_FOUND));
	}

	@Test
	void allowsConcurrentJoinsAndKeepsOneRowPerUser() throws Exception {
		long anotherAttendee = insertUser();
		var start = new CountDownLatch(1);
		try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
			var first = workers.submit(() -> {
				start.await();
				return participation.join(room, attendee);
			});
			var duplicate = workers.submit(() -> {
				start.await();
				return participation.join(room, attendee);
			});
			var another = workers.submit(() -> {
				start.await();
				return participation.join(room, anotherAttendee);
			});
			start.countDown();
			var expected = new RoomVisit(room, "큐콕 행사", "SCHEDULED", Role.PARTICIPANT);
			assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo(expected);
			assertThat(duplicate.get(10, TimeUnit.SECONDS)).isEqualTo(expected);
			assertThat(another.get(10, TimeUnit.SECONDS)).isEqualTo(expected);
		}

		assertThat(participantCount(attendee)).isEqualTo(1);
		assertThat(participantCount(anotherAttendee)).isEqualTo(1);
	}

	@Test
	void holdsTheRoomStateUntilParticipationCommits() {
		var joining = new TransactionTemplate(transactions);
		var ending = new TransactionTemplate(transactions);
		ending.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

		joining.executeWithoutResult(joinTransaction -> {
			participation.join(room, attendee);

			assertThatThrownBy(() -> ending.executeWithoutResult(endTransaction -> jdbc
				.queryForObject("SELECT id FROM chat_rooms WHERE id = ? FOR NO KEY UPDATE NOWAIT", Long.class, room)))
				.rootCause()
				.isInstanceOfSatisfying(SQLException.class, sql -> assertThat(sql.getSQLState()).isEqualTo("55P03"));
		});

		updateStatus("ENDED");
		assertThat(participation.findJoinedRoom(room, attendee).status()).isEqualTo("ENDED");
	}

	private long insertUser() {
		return jdbc.queryForObject("""
			INSERT INTO users (provider, provider_subject, nickname)
			VALUES ('google', ?, '테스트 사용자')
			RETURNING id
			""", Long.class, UUID.randomUUID().toString());
	}

	private void updateStatus(String status) {
		jdbc.update("UPDATE chat_rooms SET status = ? WHERE id = ?", status, room);
	}

	private int participantCount(long userId) {
		return jdbc.queryForObject("""
			SELECT count(*) FROM chat_room_participants WHERE chat_room_id = ? AND user_id = ?
			""", Integer.class, room, userId);
	}

	private OffsetDateTime firstJoinedAt(long userId) {
		return jdbc.queryForObject("""
			SELECT joined_at FROM chat_room_participants WHERE chat_room_id = ? AND user_id = ?
			""", OffsetDateTime.class, room, userId);
	}
}
