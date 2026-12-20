package com.team12.platform.giveaway.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.team12.platform.common.exception.ApiException;
import com.team12.platform.giveaway.coupon.CouponCode;
import com.team12.platform.giveaway.coupon.S3Service;
import com.team12.platform.giveaway.coupon.TestImages;
import com.team12.platform.giveaway.service.CouponService.CouponUpload;

/**
 * 실제 PostgreSQL 제약과 잠금으로 쿠폰 등록·재고·삭제를 검증한다. S3는 목으로 대신하고 키 발급만 흉내 낸다.
 */
@ActiveProfiles("api")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = "FLYWAY_ENABLED=true")
class CouponServiceDatabaseTest {
	private static final byte[] PNG = TestImages.png();

	@Autowired
	private CouponService service;

	@Autowired
	private ActiveGiveawayService activeGiveaways;

	@Autowired
	private JdbcTemplate database;

	@MockitoBean
	private S3Service storage;

	private long hostId;
	private long winnerUserId;
	private long roomId;
	private long giveawayId;
	private final String run = UUID.randomUUID().toString();

	@BeforeEach
	void setUp() {
		hostId = insertUser("host");
		winnerUserId = insertUser("개발자짱");
		roomId = database.queryForObject("""
			INSERT INTO chat_rooms (host_id, title, join_code) VALUES (?, '행사', ?) RETURNING id
			""", Long.class, hostId, "C" + System.nanoTime());
		giveawayId = insertGiveaway("RANDOM", "SCHEDULED");
	}

	@AfterEach
	void cleanUp() {
		database.update("""
			DELETE FROM coupons WHERE giveaway_id IN (SELECT id FROM giveaways WHERE chat_room_id = ?)
			""", roomId);
		database.update("""
			DELETE FROM giveaway_winners WHERE giveaway_id IN (SELECT id FROM giveaways WHERE chat_room_id = ?)
			""", roomId);
		database.update("DELETE FROM giveaways WHERE chat_room_id = ?", roomId);
		database.update("DELETE FROM chat_rooms WHERE id = ?", roomId);
		database.update("DELETE FROM users WHERE id IN (?, ?)", hostId, winnerUserId);
		database.update("DELETE FROM coupon_image_deletions WHERE image_key LIKE ?", "image-%-" + run);
	}

	@Test
	void storesAvailableCouponsWithHashedCodeOnly() {
		var expiresAt = Instant.now().plus(30, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MICROS);

		var result = service.register(hostId, giveawayId, List.of(upload(code("A")), upload(code("B"))), expiresAt);

		assertThat(result.createdIds()).hasSize(2);
		var rows = database.queryForList("""
			SELECT code, image_key, status, expires_at FROM coupons WHERE giveaway_id = ? ORDER BY id
			""", giveawayId);
		assertThat(rows).hasSize(2).allSatisfy(row -> {
			assertThat(row.get("status")).isEqualTo("AVAILABLE");
			assertThat(row.get("image_key")).isNotNull();
			assertThat(((java.sql.Timestamp)row.get("expires_at")).toInstant()).isEqualTo(expiresAt);
		});
		assertThat(rows.get(0).get("code")).isEqualTo(CouponCode.hash(code("A")).orElseThrow());
	}

	@Test
	void registeredImagesAreNotLeftScheduledForDeletion() {
		var result = service.register(hostId, giveawayId, List.of(upload(code("A")), upload(code("B"))), null);

		var keys = database.queryForList("SELECT image_key FROM coupons WHERE giveaway_id = ?", String.class,
			giveawayId);
		assertThat(keys).hasSize(result.createdIds().size());
		for (String key : keys) {
			assertThat(scheduledForDeletion(key)).isFalse();
		}
	}

	@Test
	void reportsCodesAlreadyRegisteredInAnyGiveaway() {
		long otherGiveaway = insertGiveaway("RANDOM", "SCHEDULED");
		service.register(hostId, otherGiveaway, List.of(upload(code("A"))), null);

		var result = service.register(hostId, giveawayId,
			List.of(upload(code("A").toLowerCase()), upload(code("B"))), null);

		assertThat(result.createdIds()).hasSize(1);
		assertThat(result.duplicateFileNames()).containsExactly(code("A").toLowerCase() + ".png");
		assertThatThrownBy(() -> service.register(hostId, giveawayId, List.of(upload(code("B"))), null))
			.isInstanceOfSatisfying(ApiException.class,
				error -> assertThat(error.code()).isEqualTo("DUPLICATE_COUPON"));
	}

	@Test
	void concurrentRegistrationOfSameCodeKeepsOneCoupon() throws Exception {
		var ready = new CountDownLatch(1);
		Callable<Integer> register = () -> {
			ready.await();
			try {
				return service.register(hostId, giveawayId, List.of(upload(code("SAME"))), null).createdIds().size();
			} catch (ApiException duplicate) {
				assertThat(duplicate.code()).isEqualTo("DUPLICATE_COUPON");
				return 0;
			}
		};
		List<Future<Integer>> results = new ArrayList<>();
		try (var executor = Executors.newFixedThreadPool(4)) {
			for (int i = 0; i < 4; i++) {
				results.add(executor.submit(register));
			}
			ready.countDown();
			int created = 0;
			for (var result : results) {
				created += result.get();
			}
			assertThat(created).isEqualTo(1);
		}
		assertThat(database.queryForObject("SELECT count(*) FROM coupons WHERE code = ?", Integer.class,
			CouponCode.hash(code("SAME")).orElseThrow())).isEqualTo(1);
	}

	@Test
	void rejectsRegistrationForFirstComeInProgress() {
		long firstCome = insertGiveaway("FIRST_COME", "OPEN");

		assertThatThrownBy(() -> service.register(hostId, firstCome, List.of(upload(code("A"))), null))
			.isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo("INVALID_STATE"));
		verify(storage, never()).upload(anyString(), any(), anyLong(), anyString());
	}

	@Test
	void openFirstComeUsesTheSameAvailableStockAndNeverExceedsCapacity() {
		assignOneCoupon();
		insertCoupon(code("OLD"), "now() - interval '1 day'");
		insertCoupon(code("NEW"), "now() + interval '1 day'");
		database.update("""
			UPDATE giveaways SET type = 'FIRST_COME', status = 'OPEN', opens_at = now(), winner_count = 1
			WHERE id = ?
			""", giveawayId);

		var stock = service.findStock(hostId, giveawayId);
		assertThat(stock.availableCount()).isOne();
		var first = activeGiveaways.findByRoom(roomId).getFirst();
		assertThat(first.effectiveCapacity()).isEqualTo(first.winnerCount() + stock.availableCount());

		insertCoupon(code("A"), "NULL");
		insertCoupon(code("B"), "NULL");
		assertThat(service.findStock(hostId, giveawayId).availableCount()).isEqualTo(3);
		assertThat(activeGiveaways.findByRoom(roomId).getFirst().effectiveCapacity()).isEqualTo(3);
	}

	@Test
	void showsStockWithMaskedWinnerAndExcludesExpiredFromAvailableCount() {
		service.register(hostId, giveawayId, List.of(upload(code("A")), upload(code("B"))), null);
		long expired = insertCoupon(code("OLD"), "now() - interval '1 day'");
		long assigned = assignOneCoupon();

		var stock = service.findStock(hostId, giveawayId);

		assertThat(stock.availableCount()).isEqualTo(2);
		assertThat(stock.coupons()).hasSize(4);
		assertThat(stock.coupons()).filteredOn(coupon -> coupon.couponId() == assigned)
			.singleElement()
			.satisfies(coupon -> {
				assertThat(coupon.status()).isEqualTo("ASSIGNED");
				assertThat(coupon.assignedTo()).isEqualTo("개발***");
			});
		assertThat(stock.coupons()).filteredOn(coupon -> coupon.couponId() == expired)
			.singleElement()
			.satisfies(coupon -> assertThat(coupon.assignedTo()).isNull());
		assertThatThrownBy(() -> service.findStock(winnerUserId, giveawayId))
			.isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo("FORBIDDEN"));
	}

	@Test
	void deletesAvailableCouponAndItsImage() {
		long couponId = insertCoupon(code("A"), "NULL");

		service.delete(hostId, couponId);

		assertThat(database.queryForObject("SELECT count(*) FROM coupons WHERE id = ?", Integer.class, couponId))
			.isZero();
		verify(storage).delete("image-" + code("A"));
		assertThat(scheduledForDeletion("image-" + code("A"))).isFalse();
		assertThatThrownBy(() -> service.delete(hostId, couponId))
			.isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo("NOT_FOUND"));
	}

	@Test
	void keepsImageKeyForRetryWhenObjectDeletionFails() {
		long couponId = insertCoupon(code("A"), "NULL");
		doThrow(new IllegalStateException("S3 unavailable")).when(storage).delete(anyString());

		service.delete(hostId, couponId);

		assertThat(database.queryForObject("SELECT count(*) FROM coupons WHERE id = ?", Integer.class, couponId))
			.isZero();
		assertThat(scheduledForDeletion("image-" + code("A"))).isTrue();
	}

	@Test
	void keepsAssignedCoupon() {
		long couponId = assignOneCoupon();

		assertThatThrownBy(() -> service.delete(hostId, couponId))
			.isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo("INVALID_STATE"));
		assertThat(database.queryForObject("SELECT status FROM coupons WHERE id = ?", String.class, couponId))
			.isEqualTo("ASSIGNED");
		verify(storage, never()).delete(anyString());
	}

	@Test
	void rejectsDeleteByNonHostAndDuringFirstCome() {
		long couponId = insertCoupon(code("A"), "NULL");
		assertThatThrownBy(() -> service.delete(winnerUserId, couponId))
			.isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo("FORBIDDEN"));

		database.update("""
			UPDATE giveaways SET type = 'FIRST_COME', status = 'OPEN', opens_at = now(), cutoff_seq = NULL
			WHERE id = ?
			""", giveawayId);
		assertThatThrownBy(() -> service.delete(hostId, couponId))
			.isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo("INVALID_STATE"));
		assertThat(database.queryForObject("SELECT count(*) FROM coupons WHERE id = ?", Integer.class, couponId))
			.isOne();
	}

	private boolean scheduledForDeletion(String key) {
		return database.queryForObject("SELECT count(*) FROM coupon_image_deletions WHERE image_key = ?",
			Integer.class, key) == 1;
	}

	private long assignOneCoupon() {
		long couponId = insertCoupon(code("WON"), "NULL");
		long winnerId = database.queryForObject("""
			INSERT INTO giveaway_winners (giveaway_id, user_id, win_rank, status) VALUES (?, ?, 1, 'ASSIGNED')
			RETURNING id
			""", Long.class, giveawayId, winnerUserId);
		database.update("""
			UPDATE coupons SET status = 'ASSIGNED', winner_id = ?, assigned_at = now() WHERE id = ?
			""", winnerId, couponId);
		return couponId;
	}

	private long insertCoupon(String code, String expiresAtSql) {
		return database.queryForObject("""
			INSERT INTO coupons (giveaway_id, code, image_key, status, expires_at)
			VALUES (?, ?, ?, 'AVAILABLE', %s) RETURNING id
			""".formatted(expiresAtSql), Long.class, giveawayId, CouponCode.hash(code).orElseThrow(), "image-" + code);
	}

	private long insertGiveaway(String type, String status) {
		String opensAt = "OPEN".equals(status) ? "now()" : "NULL";
		return database.queryForObject("""
			INSERT INTO giveaways (chat_room_id, type, prize_name, capacity, status, opens_at)
			VALUES (?, ?, '커피', 3, ?, %s) RETURNING id
			""".formatted(opensAt), Long.class, roomId, type, status);
	}

	private String code(String name) {
		return name + "-" + run;
	}

	private static CouponUpload upload(String code) {
		return new CouponUpload(code + ".png", new ByteArrayResource(PNG), PNG.length, code);
	}

	private long insertUser(String name) {
		return database.queryForObject("""
			INSERT INTO users (provider, provider_subject, nickname) VALUES ('google', ?, ?) RETURNING id
			""", Long.class, name + "-" + System.nanoTime(), name);
	}
}
