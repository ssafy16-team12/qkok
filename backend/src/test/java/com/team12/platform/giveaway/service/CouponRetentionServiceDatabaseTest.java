package com.team12.platform.giveaway.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.team12.platform.giveaway.coupon.S3Service;

/**
 * persister Worker 역할로 실제 PostgreSQL에서 SPEC 18장의 보관 기한 판정을 검증한다. S3는 목으로 삭제 호출만 확인한다.
 */
@ActiveProfiles("persister")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = "spring.flyway.enabled=true")
class CouponRetentionServiceDatabaseTest {
	@Autowired
	private CouponRetentionService service;

	@Autowired
	private CouponImageDeletionService deletions;

	@Autowired
	private JdbcTemplate database;

	@MockitoBean
	private S3Service storage;

	private final List<Long> users = new ArrayList<>();
	private long hostId;
	private long winnerUserId;
	private final String run = UUID.randomUUID().toString();

	@BeforeEach
	void setUp() {
		hostId = insertUser("host");
		winnerUserId = insertUser("winner");
	}

	@AfterEach
	void cleanUp() {
		String rooms = "SELECT id FROM chat_rooms WHERE host_id = ?";
		String giveaways = "SELECT id FROM giveaways WHERE chat_room_id IN (" + rooms + ")";
		database.update("DELETE FROM coupons WHERE giveaway_id IN (" + giveaways + ")", hostId);
		database.update("DELETE FROM giveaway_winners WHERE giveaway_id IN (" + giveaways + ")", hostId);
		database.update("DELETE FROM giveaways WHERE chat_room_id IN (" + rooms + ")", hostId);
		database.update("DELETE FROM chat_rooms WHERE host_id = ?", hostId);
		users.forEach(id -> database.update("DELETE FROM users WHERE id = ?", id));
		database.update("DELETE FROM coupon_image_deletions WHERE image_key LIKE ?", "%-" + run);
	}

	@Test
	void voidsUnassignedCouponsSevenDaysAfterEventEnd() {
		long oldGiveaway = insertGiveaway(insertRoom("ENDED", "8 days"), "FIRST_COME", "CLOSED");
		long expired = insertAvailable(oldGiveaway, "old");
		long recentGiveaway = insertGiveaway(insertRoom("ENDED", "6 days"), "RANDOM", "DRAWN");
		long recent = insertAvailable(recentGiveaway, "recent");
		long liveGiveaway = insertGiveaway(insertRoom("LIVE", null), "RANDOM", "SCHEDULED");
		long live = insertAvailable(liveGiveaway, "live");

		assertThat(service.purgeUnassigned()).isGreaterThanOrEqualTo(1);

		assertThat(coupon(expired)).containsEntry("status", "VOID").containsEntry("image_key", null);
		assertThat(scheduled("image-old-" + run)).isTrue();
		assertThat(coupon(recent)).containsEntry("status", "AVAILABLE");
		assertThat(coupon(live)).containsEntry("status", "AVAILABLE");
		assertThat(scheduled("image-recent-" + run)).isFalse();
		assertThat(scheduled("image-live-" + run)).isFalse();
		verifyNoInteractions(storage);
	}

	@Test
	void keepsStockOfRandomGiveawayWaitingForDraw() {
		long pendingDraw = insertGiveaway(insertRoom("ENDED", "30 days"), "RANDOM", "CLOSED");
		long couponId = insertAvailable(pendingDraw, "pending");

		service.purgeUnassigned();

		assertThat(coupon(couponId)).containsEntry("status", "AVAILABLE");
		assertThat(scheduled("image-pending-" + run)).isFalse();
	}

	@Test
	void removesAssignedImagesAfterRetentionButKeepsRows() {
		long liveGiveaway = insertGiveaway(insertRoom("LIVE", null), "RANDOM", "DRAWN");
		long expiredLongAgo = insertAssigned(liveGiveaway, "expired", "now() - interval '31 days'", 1);
		long expiredRecently = insertAssigned(liveGiveaway, "fresh", "now() - interval '29 days'", 2);
		long noExpiryOldEvent = insertAssigned(insertGiveaway(insertRoom("ENDED", "366 days"), "RANDOM", "DRAWN"),
			"year-old", "NULL", 1);
		long noExpiryRecentEvent = insertAssigned(insertGiveaway(insertRoom("ENDED", "200 days"), "RANDOM",
			"DRAWN"), "half-year", "NULL", 1);

		assertThat(service.purgeAssigned()).isGreaterThanOrEqualTo(2);

		assertThat(coupon(expiredLongAgo)).containsEntry("status", "ASSIGNED").containsEntry("image_key", null);
		assertThat(coupon(noExpiryOldEvent)).containsEntry("status", "ASSIGNED").containsEntry("image_key", null);
		assertThat(coupon(expiredRecently)).containsEntry("image_key", "image-fresh-" + run);
		assertThat(coupon(noExpiryRecentEvent)).containsEntry("image_key", "image-half-year-" + run);
		assertThat(scheduled("image-expired-" + run)).isTrue();
		assertThat(scheduled("image-year-old-" + run)).isTrue();
		assertThat(scheduled("image-fresh-" + run)).isFalse();
		assertThat(scheduled("image-half-year-" + run)).isFalse();
	}

	@Test
	void deletesScheduledObjectsOneByOneAndPostponesFailures() {
		String failing = "image-failing-" + run;
		String healthy = "image-healthy-" + run;
		String notDue = "image-not-due-" + run;
		database.update("INSERT INTO coupon_image_deletions (image_key) VALUES (?), (?)", failing, healthy);
		database.update("""
			INSERT INTO coupon_image_deletions (image_key, next_attempt_at) VALUES (?, now() + interval '1 hour')
			""", notDue);
		doThrow(new IllegalStateException("S3 unavailable")).when(storage).delete(failing);

		deletions.processDue(1000);

		verify(storage).delete(healthy);
		verify(storage, never()).delete(notDue);
		assertThat(scheduled(healthy)).isFalse();
		assertThat(scheduled(notDue)).isTrue();
		var retry = database.queryForMap("""
			SELECT attempts, next_attempt_at > now() AS later FROM coupon_image_deletions WHERE image_key = ?
			""", failing);
		assertThat(retry).containsEntry("attempts", 1).containsEntry("later", true);
	}

	@Test
	void retriesTheSameKeyAfterAFailure() {
		long giveaway = insertGiveaway(insertRoom("ENDED", "8 days"), "RANDOM", "DRAWN");
		insertAvailable(giveaway, "retry");
		String key = "image-retry-" + run;
		service.purgeUnassigned();
		doThrow(new IllegalStateException("S3 unavailable")).when(storage).delete(key);
		deletions.processDue(1000);
		assertThat(scheduled(key)).isTrue();

		reset(storage);
		database.update("UPDATE coupon_image_deletions SET next_attempt_at = now() WHERE image_key = ?", key);
		deletions.processDue(1000);

		verify(storage).delete(key);
		assertThat(scheduled(key)).isFalse();
	}

	private boolean scheduled(String key) {
		return database.queryForObject("SELECT count(*) FROM coupon_image_deletions WHERE image_key = ?",
			Integer.class, key) == 1;
	}

	private Map<String, Object> coupon(long id) {
		return database.queryForMap("SELECT status, image_key FROM coupons WHERE id = ?", id);
	}

	private long insertRoom(String status, String endedAgo) {
		String endedAt = endedAgo == null ? "NULL" : "now() - interval '" + endedAgo + "'";
		return database.queryForObject("""
			INSERT INTO chat_rooms (host_id, title, join_code, status, ended_at)
			VALUES (?, '행사', ?, ?, %s) RETURNING id
			""".formatted(endedAt), Long.class, hostId, "R" + System.nanoTime(), status);
	}

	private long insertGiveaway(long roomId, String type, String status) {
		String opensAt = "FIRST_COME".equals(type) && !"SCHEDULED".equals(status) ? "now()" : "NULL";
		String cutoff = "RANDOM".equals(type) && !"SCHEDULED".equals(status) ? "10" : "NULL";
		return database.queryForObject("""
			INSERT INTO giveaways (chat_room_id, type, prize_name, capacity, status, opens_at, cutoff_seq)
			VALUES (?, ?, '커피', 5, ?, %s, %s) RETURNING id
			""".formatted(opensAt, cutoff), Long.class, roomId, type, status);
	}

	private long insertAvailable(long giveawayId, String name) {
		return database.queryForObject("""
			INSERT INTO coupons (giveaway_id, code, image_key, status) VALUES (?, ?, ?, 'AVAILABLE') RETURNING id
			""", Long.class, giveawayId, code(name), "image-" + name + "-" + run);
	}

	private long insertAssigned(long giveawayId, String name, String expiresAtSql, int rank) {
		long winnerId = database.queryForObject("""
			INSERT INTO giveaway_winners (giveaway_id, user_id, win_rank, status) VALUES (?, ?, ?, 'ASSIGNED')
			RETURNING id
			""", Long.class, giveawayId, insertUserFor(rank), rank);
		return database.queryForObject("""
			INSERT INTO coupons (giveaway_id, winner_id, code, image_key, status, assigned_at, expires_at)
			VALUES (?, ?, ?, ?, 'ASSIGNED', now(), %s) RETURNING id
			""".formatted(expiresAtSql), Long.class, giveawayId, winnerId, code(name), "image-" + name + "-" + run);
	}

	private long insertUserFor(int rank) {
		return rank == 1 ? winnerUserId : insertUser("winner" + rank);
	}

	private static String code(String name) {
		// coupons.code는 64자 해시 자리이므로 겹치지 않는 64자 값을 쓴다.
		return (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", "");
	}

	private long insertUser(String name) {
		long id = database.queryForObject("""
			INSERT INTO users (provider, provider_subject, nickname) VALUES ('google', ?, ?) RETURNING id
			""", Long.class, name + "-" + System.nanoTime(), name);
		users.add(id);
		return id;
	}
}
