package com.team12.platform.room.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import java.util.UUID;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.team12.platform.common.exception.ApiException;
import com.team12.platform.room.repository.RoomRepository.RoomSummary;

@ActiveProfiles("api")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = "FLYWAY_ENABLED=false")
class RoomCreationDatabaseTest {
	private static final String SCHEMA = "room_creation_" + UUID.randomUUID().toString().replace("-", "");

	@Autowired
	private RoomCreationService rooms;

	@Autowired
	private RoomLookupService roomLookup;

	@Autowired
	private JdbcTemplate database;

	@MockitoBean
	private JoinCodeGenerator joinCodes;

	@DynamicPropertySource
	static void configureSchema(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.hikari.schema", () -> SCHEMA);
	}

	@BeforeAll
	static void createSchema(
		@Autowired
		JdbcTemplate database,
		@Autowired
		DataSource dataSource) {
		database.execute("CREATE SCHEMA " + SCHEMA);
		new ResourceDatabasePopulator(new ClassPathResource("db/migration/V2__create_core_schema.sql"),
			new ClassPathResource("db/migration/V17__add_user_withdrawal.sql"))
			.execute(dataSource);
	}

	@AfterAll
	static void dropSchema(
		@Autowired
		JdbcTemplate database) {
		database.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
	}

	@Test
	void savesTheScheduledRoomAndTheHostParticipationTogether() {
		long hostId = insertUser("host");
		when(joinCodes.generate()).thenReturn("QKOK2345");

		var created = rooms.create(hostId, "  큐콕 행사  ");

		assertThat(created.joinCode()).isEqualTo("QKOK2345");
		assertThat(database.queryForMap("""
			SELECT r.title, r.status, r.host_id, p.user_id
			FROM chat_rooms r
			JOIN chat_room_participants p ON p.chat_room_id = r.id
			WHERE r.id = ?
			""", created.id()))
			.containsEntry("title", "큐콕 행사")
			.containsEntry("status", "SCHEDULED")
			.containsEntry("host_id", hostId)
			.containsEntry("user_id", hostId);
	}

	@Test
	void readsTheCreatedRoomByItsJoinCodeWithoutAddingAParticipant() {
		long hostId = insertUser("lookup-host");
		when(joinCodes.generate()).thenReturn("LOOKP234", "OTHER234");
		var created = rooms.create(hostId, "조회할 행사");
		rooms.create(hostId, "다른 행사");

		assertThat(roomLookup.findByJoinCode(created.joinCode()))
			.contains(new RoomSummary(created.id(), "조회할 행사", "SCHEDULED"));
		assertThat(roomLookup.findByJoinCode("UNKNOWN2")).isEmpty();
		assertThat(database.queryForList("SELECT user_id FROM chat_room_participants WHERE chat_room_id = ?",
			Long.class, created.id())).containsExactly(hostId);
	}

	@Test
	void retriesAJoinCodeCollisionWithoutChangingTheExistingRoom() {
		long hostId = insertUser("collision");
		when(joinCodes.generate()).thenReturn("CLASH234", "CLASH234", "FRESH234");
		var existing = rooms.create(hostId, "첫 행사");

		var created = rooms.create(hostId, "두 번째 행사");

		assertThat(created.joinCode()).isEqualTo("FRESH234");
		assertThat(created.id()).isNotEqualTo(existing.id());
		assertThat(database.queryForObject("SELECT id FROM chat_rooms WHERE join_code = 'CLASH234'", Long.class))
			.isEqualTo(existing.id());
	}

	@Test
	void rejectsAWithdrawnHostWithoutCreatingARoom() {
		long hostId = insertUser("withdrawn-host");
		database.update("UPDATE users SET deleted_at = now() WHERE id = ?", hostId);
		when(joinCodes.generate()).thenReturn("GONE2345");

		assertThatThrownBy(() -> rooms.create(hostId, "탈퇴 후 행사")).isInstanceOfSatisfying(ApiException.class,
			error -> assertThat(error.code()).isEqualTo("UNAUTHENTICATED"));
		assertThat(database.queryForObject("SELECT count(*) FROM chat_rooms WHERE host_id = ?", Integer.class, hostId))
			.isZero();
	}

	@Test
	void rollsBackTheRoomWhenHostParticipationCannotBeSaved() {
		long hostId = insertUser("rollback");
		when(joinCodes.generate()).thenReturn("FAIL2345");
		database.execute("""
			ALTER TABLE chat_room_participants ADD CONSTRAINT reject_new_participant CHECK (false) NOT VALID
			""");
		try {
			assertThatThrownBy(() -> rooms.create(hostId, "롤백 행사"))
				.isInstanceOf(DataIntegrityViolationException.class);
			assertThat(database.queryForObject("SELECT count(*) FROM chat_rooms WHERE join_code = 'FAIL2345'",
				Integer.class)).isZero();
		} finally {
			database.execute("ALTER TABLE chat_room_participants DROP CONSTRAINT reject_new_participant");
		}
	}

	@Test
	void rejectsBlankAndOverlongTitlesBeforeInserting() {
		long hostId = insertUser("title");

		assertThatThrownBy(() -> rooms.create(hostId, "  ")).isInstanceOf(InvalidRoomTitleException.class);
		assertThatThrownBy(() -> rooms.create(hostId, "가".repeat(201))).isInstanceOf(InvalidRoomTitleException.class);
		assertThat(database.queryForObject("SELECT count(*) FROM chat_rooms WHERE host_id = ?", Integer.class, hostId))
			.isZero();
	}

	private long insertUser(String subject) {
		return database.queryForObject("""
			INSERT INTO users (provider, provider_subject, nickname)
			VALUES ('google', ?, '테스트 호스트')
			RETURNING id
			""", Long.class, subject);
	}
}
