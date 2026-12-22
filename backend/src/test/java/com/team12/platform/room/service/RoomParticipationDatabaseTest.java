package com.team12.platform.room.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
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
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.team12.platform.common.exception.ApiExceptionHandler;
import com.team12.platform.room.api.RoomController;
import com.team12.platform.room.service.RoomParticipationException.Reason;
import com.team12.platform.room.service.RoomParticipationService.JoinedRoom;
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

	@Autowired
	private RoomController controller;

	@Autowired
	private ApiExceptionHandler apiErrors;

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
		attendee = insertUser();
		room = creation.create(host, "큐콕 행사").id();
	}

	@ParameterizedTest
	@ValueSource(strings = {"SCHEDULED", "LIVE"})
	void savesTheFirstParticipationAndReturnsTheCurrentRoom(String status) {
		updateStatus(status);

		assertThat(participation.join(room, attendee))
			.isEqualTo(new RoomVisit(room, "큐콕 행사", status, Role.PARTICIPANT, List.of()));

		assertThat(participantCount(attendee)).isEqualTo(1);
		assertThat(participation.findJoinedRoom(room, attendee))
			.isEqualTo(new RoomVisit(room, "큐콕 행사", status, Role.PARTICIPANT, List.of()));
	}

	@Test
	void restoresOnlyActiveGiveawaysAndRecomputesTheOpenFirstComeLimit() throws Exception {
		updateStatus("LIVE");
		long other = creation.create(host, "다른 행사").id();
		long first = jdbc.queryForObject("""
			INSERT INTO giveaways (chat_room_id, type, prize_name, capacity, status)
			VALUES (?, 'FIRST_COME', '커피', 5, 'SCHEDULED') RETURNING id
			""", Long.class, room);
		jdbc.update("""
			INSERT INTO giveaways (chat_room_id, type, prize_name, capacity, status)
			SELECT ?, 'RANDOM', state, 10, state FROM unnest(ARRAY['OPEN','CLOSED','DRAWN','CANCELLED','OPEN']) state
			""", room);
		jdbc.update("""
			INSERT INTO giveaways (chat_room_id, type, prize_name, capacity, status)
			VALUES (?, 'RANDOM', '다른 행사 경품', 3, 'OPEN')
			""", other);
		var mvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(apiErrors).build();
		mvc.perform(get("/api/events/{id}", room).principal(() -> Long.toString(attendee)))
			.andExpect(status().isForbidden());
		mvc.perform(post("/api/events/{id}/join", room).principal(() -> Long.toString(attendee)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.activeGiveaways.length()").value(3))
			.andExpect(jsonPath("$.activeGiveaways[0].status").value("SCHEDULED"))
			.andExpect(jsonPath("$.activeGiveaways[0].effectiveCapacity").value(5))
			.andExpect(jsonPath("$.activeGiveaways[2].type").value("RANDOM"));

		jdbc.update("UPDATE giveaways SET status='OPEN', opens_at=now(), winner_count=1 WHERE id=?", first);
		jdbc.update("""
			INSERT INTO coupons (giveaway_id, code, image_key, expires_at, status)
			VALUES (?, 'a', 'private', NULL, 'AVAILABLE'), (?, 'b', 'expired', now() - interval '1 day', 'AVAILABLE'),
				(?, 'c', NULL, NULL, 'VOID')
			""", first, first, first);
		mvc.perform(get("/api/events/{id}", room).principal(() -> Long.toString(attendee)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.activeGiveaways[0].prizeName").value("커피"))
			.andExpect(jsonPath("$.activeGiveaways[0].winnerCount").value(1))
			.andExpect(jsonPath("$.activeGiveaways[0].effectiveCapacity").value(2))
			.andExpect(jsonPath("$.activeGiveaways[0].imageKey").doesNotExist());
		assertThat(participation.findJoinedRoom(room, host).activeGiveaways())
			.isEqualTo(participation.join(room, attendee).activeGiveaways());
		updateStatus("ENDED");
		assertThat(participation.findJoinedRoom(room, host).activeGiveaways()).isEmpty();
	}

	@Test
	void rejectsJoinAndAllowsOnlyExistingParticipantsToReadAnEndedRoom() throws Exception {
		var hostJoinedAt = firstJoinedAt(host);
		var joined = participation.join(room, attendee);
		var attendeeJoinedAt = firstJoinedAt(attendee);
		assertThat(participation.join(room, attendee)).isEqualTo(joined);
		assertThat(firstJoinedAt(attendee)).isEqualTo(attendeeJoinedAt);
		updateStatus("ENDED");

		var mvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(apiErrors).build();
		for (long member : new long[] {host, attendee}) {
			mvc.perform(post("/api/events/{id}/join", room).principal(() -> Long.toString(member)))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("INVALID_STATE"));
		}
		mvc.perform(get("/api/events/{id}", room).principal(() -> Long.toString(host)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("ENDED"))
			.andExpect(jsonPath("$.myRole").value("HOST"));
		mvc.perform(get("/api/events/{id}", room).principal(() -> Long.toString(attendee)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("ENDED"))
			.andExpect(jsonPath("$.myRole").value("PARTICIPANT"));
		long visitor = insertUser();
		mvc.perform(get("/api/events/{id}", room).principal(() -> Long.toString(visitor)))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("NOT_JOINED"));

		assertThat(firstJoinedAt(host)).isEqualTo(hostJoinedAt);
		assertThat(firstJoinedAt(attendee)).isEqualTo(attendeeJoinedAt);
		assertThat(participantCount(host)).isEqualTo(1);
		assertThat(participantCount(attendee)).isEqualTo(1);
		assertThat(participantCount(visitor)).isZero();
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
			var expected = new RoomVisit(room, "큐콕 행사", "SCHEDULED", Role.PARTICIPANT, List.of());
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

	@Test
	void listsOnlyTheUsersJoinedRoomsNewestFirstWithTheirRoles() {
		creation.create(host, "입장하지 않은 행사");
		long hosted = creation.create(attendee, "내가 연 행사").id();
		participation.join(room, attendee);
		jdbc.update("""
			UPDATE chat_room_participants SET joined_at = now() - interval '1 hour'
			WHERE chat_room_id = ? AND user_id = ?
			""", room, attendee);
		updateStatus("ENDED");

		assertThat(participation.findJoinedRooms(attendee))
			.extracting(JoinedRoom::id, JoinedRoom::title, JoinedRoom::status, JoinedRoom::myRole)
			.containsExactly(
				tuple(hosted, "내가 연 행사", "SCHEDULED", Role.HOST),
				tuple(room, "큐콕 행사", "ENDED", Role.PARTICIPANT));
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
