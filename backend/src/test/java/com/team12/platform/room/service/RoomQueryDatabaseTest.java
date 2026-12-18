package com.team12.platform.room.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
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

import com.team12.platform.chat.ws.TestJwt;

@ActiveProfiles("chat")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = "FLYWAY_ENABLED=false")
class RoomQueryDatabaseTest {
	private static final String SCHEMA = "room_query_" + UUID.randomUUID().toString().replace("-", "");
	private static final TestJwt JWT = TestJwt.create();

	@Autowired
	private RoomQueryService rooms;

	@Autowired
	private JdbcTemplate database;

	@DynamicPropertySource
	static void configureSchema(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.hikari.schema", () -> SCHEMA);
		JWT.properties().forEach((name, value) -> registry.add(name, () -> value));
		registry.add("qkok.chat.allowed-origins", () -> "https://qkok.example");
	}

	@BeforeAll
	static void createSchema(
		@Autowired
		JdbcTemplate database,
		@Autowired
		DataSource dataSource) {
		database.execute("CREATE SCHEMA " + SCHEMA);
		new ResourceDatabasePopulator(new ClassPathResource("db/migration/V2__create_core_schema.sql"))
			.execute(dataSource);
	}

	@AfterAll
	static void dropSchema(
		@Autowired
		JdbcTemplate database) {
		database.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
	}

	@Test
	@DisplayName("호스트와 일반 참여자는 각자의 닉네임을 받는다")
	void findsHostAndParticipantNicknames() {
		long hostId = insertUser("host-1", "호스트");
		long userId = insertUser("user-1", "참여자");
		long roomId = insertRoom(hostId, "QUERY0001");
		insertParticipant(roomId, hostId);
		insertParticipant(roomId, userId);

		assertThat(rooms.findParticipant(roomId, hostId)).contains(new RoomParticipant("호스트"));
		assertThat(rooms.findParticipant(roomId, userId)).contains(new RoomParticipant("참여자"));
	}

	@Test
	@DisplayName("입장하지 않은 방과 없는 방은 참여자로 조회되지 않는다")
	void returnsEmptyForNonParticipantAndMissingRoom() {
		long hostId = insertUser("host-2", "호스트2");
		long otherId = insertUser("user-2", "다른방참여자");
		long roomId = insertRoom(hostId, "QUERY0002");
		long otherRoomId = insertRoom(hostId, "QUERY0003");
		insertParticipant(otherRoomId, otherId);
		long missingRoomId = Long.MAX_VALUE;

		assertThat(rooms.findParticipant(roomId, otherId)).isEmpty();
		assertThat(rooms.findParticipant(missingRoomId, otherId)).isEmpty();
		assertThat(rooms.findStatus(missingRoomId)).isEmpty();
	}

	@Test
	@DisplayName("행사가 끝났어도 원래 그 방에 들어와 있던 사람은 여전히 참여자로 인정된다")
	void findsParticipantOfEndedRoom() {
		long hostId = insertUser("host-3", "호스트3");
		long userId = insertUser("user-3", "종료방참여자");
		long roomId = insertRoom(hostId, "QUERY0004");
		insertParticipant(roomId, userId);
		updateStatus(roomId, "ENDED");

		assertThat(rooms.findParticipant(roomId, userId)).contains(new RoomParticipant("종료방참여자"));
	}

	@Test
	@DisplayName("방 상태는 SCHEDULED에서 LIVE, ENDED로 바뀐 값을 그대로 읽는다")
	void readsStatusChanges() {
		long hostId = insertUser("host-4", "호스트4");
		long roomId = insertRoom(hostId, "QUERY0005");

		assertThat(rooms.findStatus(roomId)).contains(RoomStatus.SCHEDULED);

		updateStatus(roomId, "LIVE");
		assertThat(rooms.findStatus(roomId)).contains(RoomStatus.LIVE);

		updateStatus(roomId, "ENDED");
		assertThat(rooms.findStatus(roomId)).contains(RoomStatus.ENDED);
	}

	private long insertUser(String subject, String nickname) {
		return database.queryForObject("""
			INSERT INTO users (provider, provider_subject, nickname)
			VALUES ('google', ?, ?)
			RETURNING id
			""", Long.class, subject, nickname);
	}

	private long insertRoom(long hostId, String joinCode) {
		return database.queryForObject("""
			INSERT INTO chat_rooms (host_id, title, join_code)
			VALUES (?, '테스트 행사', ?)
			RETURNING id
			""", Long.class, hostId, joinCode);
	}

	private void insertParticipant(long roomId, long userId) {
		database.update("""
			INSERT INTO chat_room_participants (chat_room_id, user_id)
			VALUES (?, ?)
			""", roomId, userId);
	}

	private void updateStatus(long roomId, String status) {
		database.update("""
			UPDATE chat_rooms SET status = ? WHERE id = ?
			""", status, roomId);
	}
}
