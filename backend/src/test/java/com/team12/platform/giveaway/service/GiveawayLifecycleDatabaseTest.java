package com.team12.platform.giveaway.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import com.team12.platform.chat.lua.ChatKeys;
import com.team12.platform.common.exception.ApiException;

/**
 * 선착순 시작(PRIZE-02), 랜덤 마감(PRIZE-08), 경품 카드 조회(PRIZE-04)를 실제 PostgreSQL·Redis로 검증한다.
 */
@ActiveProfiles("api")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
	"FLYWAY_ENABLED=true", "spring.data.redis.database=9"
})
class GiveawayLifecycleDatabaseTest {
	@Autowired
	private GiveawayService service;

	@Autowired
	private JdbcTemplate database;

	@Autowired
	private StringRedisTemplate redis;

	private final RedisScript<List> accept = RedisScript.of(new ClassPathResource("lua/accept_chat.lua"), List.class);
	private final List<Long> users = new ArrayList<>();
	private long hostId;
	private long participantId;
	private long roomId;

	@BeforeEach
	void setUp() {
		hostId = insertUser();
		participantId = insertUser();
		roomId = database.queryForObject("""
			INSERT INTO chat_rooms (host_id, title, join_code, status, started_at) VALUES (?, '행사', ?, 'LIVE', now())
			RETURNING id
			""", Long.class, hostId, "L" + System.nanoTime());
		database.update("INSERT INTO chat_room_participants (chat_room_id, user_id) VALUES (?, ?), (?, ?)", roomId,
			hostId, roomId, participantId);
	}

	@AfterEach
	void cleanUp() {
		redis.delete(List.of(ChatKeys.chat(roomId), ChatKeys.seq(roomId), ChatKeys.ended(roomId)));
		database.update("DELETE FROM coupons WHERE giveaway_id IN (SELECT id FROM giveaways WHERE chat_room_id = ?)",
			roomId);
		database.update("DELETE FROM giveaways WHERE chat_room_id = ?", roomId);
		database.update("DELETE FROM chat_room_participants WHERE chat_room_id = ?", roomId);
		database.update("DELETE FROM chat_rooms WHERE id = ?", roomId);
		users.forEach(id -> database.update("DELETE FROM users WHERE id = ?", id));
	}

	@Test
	void startsFirstComeAtTheRedisClockAndKeepsTheBoundaryOnRepeat() {
		long giveaway = service.prepare(hostId, roomId, "FIRST_COME", "커피", 3).id();
		insertCoupons(giveaway, 1);
		accept(participantId);
		accept(participantId);

		var started = service.start(hostId, giveaway);

		assertThat(started.status()).isEqualTo("OPEN");
		assertThat(Duration.between(started.opensAt(), OffsetDateTime.now()).abs()).isLessThan(Duration.ofSeconds(5));
		assertThat(database.queryForMap("SELECT status, opens_seq FROM giveaways WHERE id = ?", giveaway))
			.containsEntry("status", "OPEN").containsEntry("opens_seq", 2L);
		var again = service.start(hostId, giveaway);
		assertThat(again.opensAt().toInstant()).isEqualTo(started.opensAt().toInstant());
	}

	@Test
	void refusesToStartWithoutAvailableCoupon() {
		long giveaway = service.prepare(hostId, roomId, "FIRST_COME", "커피", 3).id();
		database.update(
			"""
					INSERT INTO coupons (giveaway_id, code, image_key, expires_at)
				VALUES (?, ?, 'image', now() - interval '1 day')
					""",
			giveaway, code());

		assertError(() -> service.start(hostId, giveaway), "NO_AVAILABLE_COUPON");
		assertThat(database.queryForObject("SELECT status FROM giveaways WHERE id = ?", String.class, giveaway))
			.isEqualTo("SCHEDULED");
	}

	@Test
	void appliesHostTypeAndStateChecksToStart() {
		long firstCome = service.prepare(hostId, roomId, "FIRST_COME", "커피", 3).id();
		long random = service.prepare(hostId, roomId, "RANDOM", "랜덤", 1).id();
		insertCoupons(firstCome, 1);

		assertError(() -> service.start(participantId, firstCome), "FORBIDDEN");
		assertError(() -> service.start(hostId, random), "INVALID_STATE");
		assertError(() -> service.start(hostId, Long.MAX_VALUE), "NOT_FOUND");
		database.update("UPDATE giveaways SET status = 'CANCELLED' WHERE id = ?", firstCome);
		assertError(() -> service.start(hostId, firstCome), "INVALID_STATE");
		database.update("UPDATE chat_rooms SET status = 'ENDED', ended_at = now() WHERE id = ?", roomId);
		assertError(() -> service.start(hostId, firstCome), "INVALID_STATE");
	}

	@Test
	void closesRandomAtTheCurrentSequenceAndStreamPositionOnce() {
		long giveaway = service.prepare(hostId, roomId, "RANDOM", "랜덤", 1).id();
		accept(participantId);
		accept(participantId);

		var closed = service.close(hostId, giveaway);
		accept(participantId);
		var again = service.close(hostId, giveaway);

		assertThat(closed.status()).isEqualTo("CLOSED");
		assertThat(closed.cutoffSeq()).isEqualTo(2);
		assertThat(again.cutoffSeq()).isEqualTo(2);
		Map<String, Object> row = database.queryForMap("""
			SELECT status, cutoff_seq, cutoff_stream_id, ended_at FROM giveaways WHERE id = ?
			""", giveaway);
		assertThat(row).containsEntry("status", "CLOSED").containsEntry("cutoff_seq", 2L);
		assertThat((String)row.get("cutoff_stream_id")).isEqualTo(secondStreamId());
		assertThat(row.get("ended_at")).isNotNull();
	}

	@Test
	void closesRandomWithoutChatsAtZero() {
		long giveaway = service.prepare(hostId, roomId, "RANDOM", "랜덤", 1).id();

		assertThat(service.close(hostId, giveaway).cutoffSeq()).isZero();
		assertThat(database.queryForObject("SELECT cutoff_stream_id FROM giveaways WHERE id = ?", String.class,
			giveaway)).isEqualTo("0-0");
	}

	@Test
	void appliesHostTypeAndStateChecksToClose() {
		long random = service.prepare(hostId, roomId, "RANDOM", "랜덤", 1).id();
		long firstCome = service.prepare(hostId, roomId, "FIRST_COME", "커피", 1).id();

		assertError(() -> service.close(participantId, random), "FORBIDDEN");
		assertError(() -> service.close(hostId, firstCome), "INVALID_STATE");
		database.update("UPDATE giveaways SET status = 'CANCELLED' WHERE id = ?", random);
		assertError(() -> service.close(hostId, random), "INVALID_STATE");
	}

	@Test
	void showsCardsWithHostOnlyDetails() {
		long firstCome = service.prepare(hostId, roomId, "FIRST_COME", "커피", 3).id();
		insertCoupons(firstCome, 2);
		service.start(hostId, firstCome);
		long random = service.prepare(hostId, roomId, "RANDOM", "랜덤", 5).id();

		var hostCards = service.findCards(hostId, roomId);
		var participantCards = service.findCards(participantId, roomId);

		assertThat(hostCards).extracting(card -> card.id()).containsExactly(firstCome, random);
		var hostFirstCome = hostCards.getFirst();
		assertThat(hostFirstCome.status()).isEqualTo("OPEN");
		assertThat(hostFirstCome.effectiveCapacity()).isEqualTo(2);
		assertThat(hostFirstCome.availableCoupons()).isEqualTo(2);
		assertThat(hostFirstCome.opensAt()).isNotNull();
		assertThat(hostCards.getLast().effectiveCapacity()).isNull();
		var participantFirstCome = participantCards.getFirst();
		assertThat(participantFirstCome.effectiveCapacity()).isEqualTo(2);
		assertThat(participantFirstCome.availableCoupons()).isNull();
		assertThat(participantFirstCome.opensAt()).isNull();
	}

	@Test
	void hidesCardsFromUsersWhoHaveNotJoined() {
		long stranger = insertUser();

		assertError(() -> service.findCards(stranger, roomId), "NOT_JOINED");
		assertError(() -> service.findCards(hostId, Long.MAX_VALUE), "NOT_FOUND");
	}

	private String secondStreamId() {
		var records = redis.opsForStream().range(ChatKeys.chat(roomId), org.springframework.data.domain.Range
			.unbounded());
		return records.get(1).getId().getValue();
	}

	private void accept(long userId) {
		List<?> result = redis.execute(accept, List.of(ChatKeys.seq(roomId), ChatKeys.chat(roomId),
			ChatKeys.ended(roomId)), Long.toString(userId), "참여자", "응모", UUID.randomUUID().toString());
		assertThat(result).first().isEqualTo("OK");
	}

	private void insertCoupons(long giveaway, int count) {
		for (int i = 0; i < count; i++) {
			database.update("INSERT INTO coupons (giveaway_id, code, image_key) VALUES (?, ?, 'image')", giveaway,
				code());
		}
	}

	private long insertUser() {
		long id = database.queryForObject("""
			INSERT INTO users (provider, provider_subject, nickname) VALUES ('google', ?, '사용자') RETURNING id
			""", Long.class, "life-" + System.nanoTime());
		users.add(id);
		return id;
	}

	private static String code() {
		return (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", "");
	}

	private static void assertError(ThrowingCallable call, String code) {
		assertThatThrownBy(call)
			.isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo(code));
	}
}
