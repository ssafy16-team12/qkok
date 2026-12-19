package com.team12.platform.giveaway.selection;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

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
import com.team12.platform.persist.ChatBatchPersister;
import com.team12.platform.persist.ChatBatchPersister.BatchResult;
import com.team12.platform.persist.RoomCursorRepository;

/**
 * 실제 채팅 접수 Lua → Persister 묶음 저장 경로에서 선착순 판정과 쿠폰 지급(PRIZE-07, GIFT-04)을 검증한다.
 */
@ActiveProfiles("persister")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
	"spring.flyway.enabled=true", "spring.data.redis.database=10", "qkok.persister.enabled=false",
	"qkok.giveaway.draw.enabled=false"
})
class FirstComeJudgeIntegrationTest {
	@Autowired
	private ChatBatchPersister persister;

	@Autowired
	private RoomCursorRepository cursors;

	@Autowired
	private JdbcTemplate database;

	@Autowired
	private StringRedisTemplate redis;

	private final RedisScript<List> accept = RedisScript.of(new ClassPathResource("lua/accept_chat.lua"), List.class);
	private final List<Long> users = new ArrayList<>();
	private long hostId;
	private long roomId;

	@BeforeEach
	void setUp() {
		hostId = insertUser();
		roomId = database.queryForObject("""
			INSERT INTO chat_rooms (host_id, title, join_code, status, started_at) VALUES (?, '행사', ?, 'LIVE', now())
			RETURNING id
			""", Long.class, hostId, "J" + System.nanoTime());
		cursors.ensure(roomId);
	}

	@AfterEach
	void cleanUp() {
		redis.delete(List.of(ChatKeys.chat(roomId), ChatKeys.seq(roomId), ChatKeys.ended(roomId)));
		String giveaways = "SELECT id FROM giveaways WHERE chat_room_id = " + roomId;
		database.update("DELETE FROM notifications WHERE event_id = ?", roomId);
		database.update("DELETE FROM coupons WHERE giveaway_id IN (" + giveaways + ")");
		database.update("DELETE FROM giveaway_winners WHERE giveaway_id IN (" + giveaways + ")");
		database.update("DELETE FROM giveaways WHERE chat_room_id = ?", roomId);
		database.update("DELETE FROM chat_messages WHERE chat_room_id = ?", roomId);
		database.update("DELETE FROM room_cursor WHERE chat_room_id = ?", roomId);
		database.update("DELETE FROM chat_rooms WHERE id = ?", roomId);
		users.forEach(id -> database.update("DELETE FROM users WHERE id = ?", id));
	}

	@Test
	void awardsInAcceptanceOrderWithCouponsAndNotificationsAndClosesAtCapacity() {
		long giveaway = openFirstCome(2, "now() - interval '1 hour'");
		insertCoupons(giveaway, 5);
		long first = insertUser();
		long second = insertUser();
		long third = insertUser();
		accept(first);
		accept(second);
		accept(third);

		assertThat(persister.persistNext(roomId)).isEqualTo(BatchResult.PERSISTED);

		assertThat(winners(giveaway)).containsExactly(Map.of("user_id", first, "win_rank", 1),
			Map.of("user_id", second, "win_rank", 2));
		assertThat(giveaway(giveaway)).containsEntry("status", "CLOSED").containsEntry("winner_count", 2);
		assertThat(database.queryForObject("""
			SELECT count(*) FROM coupons c JOIN giveaway_winners w ON w.id = c.winner_id
			WHERE c.giveaway_id = ? AND c.status = 'ASSIGNED'
			""", Integer.class, giveaway)).isEqualTo(2);
		assertThat(notifications()).containsExactlyInAnyOrder("WON:" + first, "COUPON_ASSIGNED:" + first,
			"WON:" + second, "COUPON_ASSIGNED:" + second);
	}

	@Test
	void ignoresChatsBeforeStartTheHostAndRepeatedEntries() throws InterruptedException {
		long giveaway = openFirstCome(5, "NULL");
		insertCoupons(giveaway, 5);
		long early = insertUser();
		long late = insertUser();
		accept(early);
		Thread.sleep(50);
		database.update("UPDATE giveaways SET opens_at = clock_timestamp() WHERE id = ?", giveaway);
		Thread.sleep(50);
		accept(hostId);
		accept(late);
		accept(late);

		persister.persistNext(roomId);

		assertThat(winners(giveaway)).containsExactly(Map.of("user_id", late, "win_rank", 1));
		assertThat(giveaway(giveaway)).containsEntry("status", "OPEN").containsEntry("winner_count", 1);
	}

	@Test
	void continuesRanksAcrossBatchesWithoutAwardingTheSameUserTwice() {
		long giveaway = openFirstCome(3, "now() - interval '1 hour'");
		insertCoupons(giveaway, 3);
		long first = insertUser();
		long second = insertUser();
		accept(first);
		persister.persistNext(roomId);
		accept(first);
		accept(second);

		persister.persistNext(roomId);

		assertThat(winners(giveaway)).containsExactly(Map.of("user_id", first, "win_rank", 1),
			Map.of("user_id", second, "win_rank", 2));
		assertThat(giveaway(giveaway)).containsEntry("status", "OPEN").containsEntry("winner_count", 2);
	}

	@Test
	void stockLimitsWinnersAndClosesWhenNoValidCouponRemains() {
		long giveaway = openFirstCome(5, "now() - interval '1 hour'");
		insertCoupons(giveaway, 1);
		database.update("""
			INSERT INTO coupons (giveaway_id, code, image_key, status, expires_at)
			VALUES (?, ?, 'expired', 'AVAILABLE', now() - interval '1 day')
			""", giveaway, code());
		long first = insertUser();
		long second = insertUser();
		accept(first);
		accept(second);

		persister.persistNext(roomId);

		assertThat(winners(giveaway)).containsExactly(Map.of("user_id", first, "win_rank", 1));
		assertThat(giveaway(giveaway)).containsEntry("status", "CLOSED").containsEntry("winner_count", 1);
	}

	@Test
	void doesNotJudgeBeforeStart() {
		long scheduled = database.queryForObject("""
			INSERT INTO giveaways (chat_room_id, type, prize_name, capacity, status)
			VALUES (?, 'FIRST_COME', '준비 중', 3, 'SCHEDULED') RETURNING id
			""", Long.class, roomId);
		insertCoupons(scheduled, 3);
		accept(insertUser());

		assertThat(persister.persistNext(roomId)).isEqualTo(BatchResult.PERSISTED);

		assertThat(winners(scheduled)).isEmpty();
		assertThat(giveaway(scheduled)).containsEntry("status", "SCHEDULED");
	}

	private long openFirstCome(int capacity, String opensAtSql) {
		return database.queryForObject("""
			INSERT INTO giveaways (chat_room_id, type, prize_name, capacity, status, opens_at)
			VALUES (?, 'FIRST_COME', '커피', ?, 'OPEN', %s) RETURNING id
			""".formatted("NULL".equals(opensAtSql) ? "now() + interval '1 hour'" : opensAtSql), Long.class,
			roomId, capacity);
	}

	private void insertCoupons(long giveaway, int count) {
		for (int i = 0; i < count; i++) {
			database.update("INSERT INTO coupons (giveaway_id, code, image_key) VALUES (?, ?, 'image')", giveaway,
				code());
		}
	}

	private List<Map<String, Object>> winners(long giveaway) {
		return database.queryForList("""
			SELECT user_id, win_rank FROM giveaway_winners WHERE giveaway_id = ? ORDER BY win_rank
			""", giveaway);
	}

	private Map<String, Object> giveaway(long giveaway) {
		return database.queryForMap("SELECT status, winner_count FROM giveaways WHERE id = ?", giveaway);
	}

	private List<String> notifications() {
		return database.queryForList("SELECT type || ':' || user_id FROM notifications WHERE event_id = ?",
			String.class, roomId);
	}

	private void accept(long userId) {
		List<?> result = redis.execute(accept, List.of(ChatKeys.seq(roomId), ChatKeys.chat(roomId),
			ChatKeys.ended(roomId)), Long.toString(userId), "참여자", "저요!", UUID.randomUUID().toString());
		assertThat(result).first().isEqualTo("OK");
	}

	private long insertUser() {
		long id = database.queryForObject("""
			INSERT INTO users (provider, provider_subject, nickname) VALUES ('google', ?, '사용자') RETURNING id
			""", Long.class, "judge-" + System.nanoTime());
		users.add(id);
		return id;
	}

	private static String code() {
		return (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", "");
	}
}
