package com.team12.platform.giveaway.selection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;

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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import com.team12.platform.chat.lua.ChatKeys;
import com.team12.platform.giveaway.event.GiveawayEvents;
import com.team12.platform.persist.ChatBatchPersister;
import com.team12.platform.persist.ChatBatchPersister.BatchResult;
import com.team12.platform.persist.RetryableBatchException;
import com.team12.platform.persist.RoomCursorRepository;

import tools.jackson.databind.json.JsonMapper;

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

	@Autowired
	private CouponAwardService awards;

	@MockitoSpyBean
	private GiveawayEvents events;

	@Autowired
	private JsonMapper json;

	@Autowired
	private org.springframework.transaction.support.TransactionTemplate transactions;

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
		verify(events).closed(roomId, giveaway, 2);
		long winnerId = database.queryForObject(
			"SELECT id FROM giveaway_winners WHERE giveaway_id = ? AND win_rank = 1",
			Long.class, giveaway);
		long couponId = database.queryForObject("SELECT id FROM coupons WHERE winner_id = ?", Long.class, winnerId);
		var won = database.queryForMap("""
			SELECT ref_id, payload::text AS payload, push_status, due_at IS NOT NULL AS due
			FROM notifications WHERE user_id = ? AND type = 'WON'
			""", first);
		assertThat(won).containsEntry("ref_id", winnerId).containsEntry("push_status", "PENDING")
			.containsEntry("due", true);
		assertThat(json.readTree((String)won.get("payload"))).isEqualTo(json.readTree(("""
			{"eventId": %d, "eventTitle": "행사", "giveawayId": %d, "prizeName": "커피", "winRank": 1, "winnerId": %d}
			""").formatted(roomId, giveaway, winnerId)));
		var assigned = database.queryForMap("""
			SELECT ref_id, payload::text AS payload, push_status FROM notifications
			WHERE user_id = ? AND type = 'COUPON_ASSIGNED'
			""", first);
		assertThat(assigned).containsEntry("ref_id", couponId).containsEntry("push_status", "PENDING");
		assertThat(json.readTree((String)assigned.get("payload"))).isEqualTo(json.readTree(("""
			{"eventId": %d, "giveawayId": %d, "winnerId": %d, "prizeName": "커피"}
			""").formatted(roomId, giveaway, winnerId)));
		assertThat((String)assigned.get("payload")).doesNotContain("code").doesNotContain("image");
	}

	@Test
	void replacementGiveawayDoesNotAwardUsersWhoAlreadyWonInTheSameLineage() {
		long original = openFirstCome(3, "now() - interval '1 hour'");
		insertCoupons(original, 1);
		long earlier = insertUser();
		accept(earlier);
		persister.persistNext(roomId);
		assertThat(winners(original)).containsExactly(Map.of("user_id", earlier, "win_rank", 1));
		database.update("UPDATE giveaways SET status = 'CLOSED', ended_at = now() WHERE id = ?", original);
		long replacement = database.queryForObject("""
			INSERT INTO giveaways (chat_room_id, type, prize_name, capacity, status, opens_at, opens_seq,
				replaces_giveaway_id, lineage_id)
			VALUES (?, 'FIRST_COME', '커피', 2, 'OPEN', now(), ?, ?, ?) RETURNING id
			""", Long.class, roomId, Long.parseLong(redis.opsForValue().get(ChatKeys.seq(roomId))), original,
			original);
		insertCoupons(replacement, 2);
		long newcomer = insertUser();
		accept(earlier);
		accept(newcomer);

		persister.persistNext(roomId);

		assertThat(winners(replacement)).containsExactly(Map.of("user_id", newcomer, "win_rank", 1));
		assertThat(giveaway(replacement)).containsEntry("status", "OPEN").containsEntry("winner_count", 1);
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
	void usesTheStartSequenceToSeparateChatsAcceptedInTheSameMicrosecond() {
		// 시작 시각은 두 채팅보다 앞서지만, 시작 순간의 순번(1)으로 첫 채팅이 시작 전에 접수되었음을 안다.
		long giveaway = openFirstCome(5, "now() - interval '1 hour'");
		database.update("UPDATE giveaways SET opens_seq = 1 WHERE id = ?", giveaway);
		insertCoupons(giveaway, 5);
		long beforeStart = insertUser();
		long afterStart = insertUser();
		accept(beforeStart);
		accept(afterStart);

		persister.persistNext(roomId);

		assertThat(winners(giveaway)).containsExactly(Map.of("user_id", afterStart, "win_rank", 1));
	}

	@Test
	void doesNotAssignACouponThatExpiredAfterTheTransactionStarted() {
		long giveaway = openFirstCome(1, "now() - interval '1 hour'");
		database.update("""
			INSERT INTO coupons (giveaway_id, code, image_key, expires_at)
			VALUES (?, ?, 'image', clock_timestamp() + interval '1 second')
			""", giveaway, code());
		long user = insertUser();

		// 트랜잭션 시작 시각(now())에는 유효했지만 배정 시점에는 만료된 쿠폰을 주지 않고 전체를 롤백한다.
		org.assertj.core.api.Assertions.assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
			database.queryForObject("SELECT now()", java.time.OffsetDateTime.class);
			sleep(1500);
			awards.award(roomId, giveaway, user, 1);
		})).isInstanceOf(RetryableBatchException.class);

		assertThat(winners(giveaway)).isEmpty();
		assertThat(database.queryForObject("SELECT status FROM coupons WHERE giveaway_id = ?", String.class,
			giveaway)).isEqualTo("AVAILABLE");
		assertThat(notifications()).isEmpty();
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

	private static void sleep(long millis) {
		try {
			Thread.sleep(millis);
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(ex);
		}
	}

	private static String code() {
		return (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", "");
	}
}
