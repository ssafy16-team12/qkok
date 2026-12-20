package com.team12.platform.giveaway.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.team12.platform.common.exception.ApiException;
import com.team12.platform.giveaway.coupon.S3Service;

/**
 * 동시 요청을 실제 트랜잭션으로 검증하므로 테스트 트랜잭션 롤백 대신 만든 행을 직접 지운다.
 */
@ActiveProfiles("api")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = "FLYWAY_ENABLED=true")
class WinnerCouponServiceDatabaseTest {
	@Autowired
	private WinnerCouponService service;

	@Autowired
	private JdbcTemplate database;

	@MockitoBean
	private S3Service storage;

	private long winnerUserId;
	private long otherUserId;
	private long roomId;
	private long giveawayId;
	private long otherRoomId;
	private long otherGiveawayId;

	@BeforeEach
	void setUp() {
		long hostId = insertUser("host");
		winnerUserId = insertUser("winner");
		otherUserId = insertUser("other");
		roomId = database.queryForObject("""
			INSERT INTO chat_rooms (host_id, title, join_code) VALUES (?, '행사', ?) RETURNING id
			""", Long.class, hostId, "C" + System.nanoTime());
		giveawayId = database.queryForObject("""
			INSERT INTO giveaways (chat_room_id, type, prize_name, capacity, winner_count, status, cutoff_seq)
			VALUES (?, 'RANDOM', '커피', 2, 1, 'DRAWN', 10) RETURNING id
			""", Long.class, roomId);
		otherRoomId = database.queryForObject("""
			INSERT INTO chat_rooms (host_id, title, join_code) VALUES (?, '다른 행사', ?) RETURNING id
			""", Long.class, hostId, "D" + System.nanoTime());
		otherGiveawayId = database.queryForObject("""
			INSERT INTO giveaways (chat_room_id, type, prize_name, capacity, winner_count, status, cutoff_seq)
			VALUES (?, 'RANDOM', '케이크', 1, 1, 'DRAWN', 10) RETURNING id
			""", Long.class, otherRoomId);
	}

	@AfterEach
	void cleanUp() {
		database.update("DELETE FROM coupons WHERE giveaway_id IN (?, ?)", giveawayId, otherGiveawayId);
		database.update("DELETE FROM giveaway_winners WHERE giveaway_id IN (?, ?)", giveawayId, otherGiveawayId);
		database.update("DELETE FROM giveaways WHERE id IN (?, ?)", giveawayId, otherGiveawayId);
		Long hostId = database.queryForObject("SELECT host_id FROM chat_rooms WHERE id = ?", Long.class, roomId);
		database.update("DELETE FROM chat_rooms WHERE id IN (?, ?)", roomId, otherRoomId);
		database.update("DELETE FROM users WHERE id IN (?, ?, ?)", hostId, winnerUserId, otherUserId);
	}

	@Test
	void claimsOwnAssignedWin() {
		long winnerId = insertAssignedWin();

		var claimed = service.claim(winnerUserId, winnerId);

		assertThat(claimed.status()).isEqualTo("CLAIMED");
		assertThat(claimed.claimedAt()).isNotNull();
		assertThat(database.queryForObject("SELECT status FROM giveaway_winners WHERE id = ?", String.class, winnerId))
			.isEqualTo("CLAIMED");
	}

	@Test
	void repeatedClaimKeepsFirstClaimTime() {
		long winnerId = insertAssignedWin();
		var first = service.claim(winnerUserId, winnerId);

		var second = service.claim(winnerUserId, winnerId);

		assertThat(second.claimedAt()).isEqualTo(first.claimedAt());
	}

	@Test
	void concurrentClaimsRecordOneClaimTime() throws Exception {
		long winnerId = insertAssignedWin();
		var ready = new CountDownLatch(1);
		Callable<WinnerCouponService.ClaimedWin> claim = () -> {
			ready.await();
			return service.claim(winnerUserId, winnerId);
		};
		List<Future<WinnerCouponService.ClaimedWin>> results = new ArrayList<>();
		try (var executor = Executors.newFixedThreadPool(4)) {
			for (int i = 0; i < 4; i++) {
				results.add(executor.submit(claim));
			}
			ready.countDown();
			var claimTimes = new ArrayList<Object>();
			for (var result : results) {
				claimTimes.add(result.get().claimedAt());
			}
			assertThat(claimTimes).containsOnly(claimTimes.get(0));
		}
		assertThat(database.queryForObject("SELECT claimed_at FROM giveaway_winners WHERE id = ?",
			OffsetDateTime.class, winnerId).toInstant()).isEqualTo(results.get(0).get().claimedAt());
	}

	@Test
	void hidesWinOfAnotherUser() {
		long winnerId = insertAssignedWin();

		assertThatThrownBy(() -> service.claim(otherUserId, winnerId))
			.isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo("NOT_FOUND"));
		assertThat(database.queryForObject("SELECT status FROM giveaway_winners WHERE id = ?", String.class, winnerId))
			.isEqualTo("ASSIGNED");
	}

	@Test
	void rejectsMissingWin() {
		assertThatThrownBy(() -> service.claim(winnerUserId, Long.MAX_VALUE))
			.isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo("NOT_FOUND"));
	}

	@Test
	void rejectsWinWithoutCoupon() {
		long winnerId = database.queryForObject("""
			INSERT INTO giveaway_winners (giveaway_id, user_id, win_rank, status)
			VALUES (?, ?, 1, 'COUPON_PENDING') RETURNING id
			""", Long.class, giveawayId, winnerUserId);

		assertThatThrownBy(() -> service.claim(winnerUserId, winnerId))
			.isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo("INVALID_STATE"));
	}

	@Test
	void listsOnlyOwnWinsNewestFirstWithEventFilter() {
		long firstWin = insertAssignedWin();
		long secondWin = insertWin(otherGiveawayId, winnerUserId, "ASSIGNED", 1, "2027-03-01T00:00:00Z");
		insertWin(otherGiveawayId, otherUserId, "ASSIGNED", 2, null);
		database.update("UPDATE giveaway_winners SET filled_at = now() - interval '1 hour' WHERE id = ?", firstWin);

		var wins = service.findWins(winnerUserId, null);

		assertThat(wins).extracting(win -> win.winnerId()).containsExactly(secondWin, firstWin);
		assertThat(wins.get(0).eventTitle()).isEqualTo("다른 행사");
		assertThat(wins.get(0).prizeName()).isEqualTo("케이크");
		assertThat(wins.get(0).couponExpiresAt()).isEqualTo(Instant.parse("2027-03-01T00:00:00Z"));
		assertThat(wins.get(1).couponExpiresAt()).isNull();
		assertThat(service.findWins(winnerUserId, roomId)).extracting(win -> win.winnerId()).containsExactly(firstWin);
		assertThat(service.findWins(winnerUserId, Long.MAX_VALUE)).isEmpty();
	}

	@Test
	void opensOwnAssignedCouponWithSignedUrl() {
		long winnerId = insertWin(giveawayId, winnerUserId, "ASSIGNED", 1, "2027-03-01T00:00:00Z");
		var url = URI.create("https://storage.example/coupon?X-Amz-Signature=abc");
		when(storage.presignedUrl("image-" + winnerId)).thenReturn(url);

		var coupon = service.openCoupon(winnerUserId, winnerId);

		assertThat(coupon.imageUrl()).isEqualTo(url);
		assertThat(coupon.expiresAt()).isEqualTo(Instant.parse("2027-03-01T00:00:00Z"));
	}

	@Test
	void neverSignsCouponOfAnotherUser() {
		long winnerId = insertAssignedWin();

		assertThatThrownBy(() -> service.openCoupon(otherUserId, winnerId))
			.isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo("NOT_FOUND"));
		assertThatThrownBy(() -> service.openCoupon(winnerUserId, Long.MAX_VALUE))
			.isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo("NOT_FOUND"));
		verifyNoInteractions(storage);
	}

	@Test
	void rejectsOpeningWithoutStoredImage() {
		long winnerId = insertAssignedWin();
		database.update("UPDATE coupons SET image_key = NULL WHERE winner_id = ?", winnerId);

		assertThatThrownBy(() -> service.openCoupon(winnerUserId, winnerId))
			.isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo("INVALID_STATE"));
		verifyNoInteractions(storage);
	}

	private long insertAssignedWin() {
		return insertWin(giveawayId, winnerUserId, "ASSIGNED", 1, null);
	}

	private long insertWin(long giveaway, long userId, String status, int rank, String couponExpiresAt) {
		long winnerId = database.queryForObject("""
			INSERT INTO giveaway_winners (giveaway_id, user_id, win_rank, status)
			VALUES (?, ?, ?, ?) RETURNING id
			""", Long.class, giveaway, userId, rank, status);
		database.update("""
			INSERT INTO coupons (giveaway_id, winner_id, code, image_key, status, assigned_at, expires_at)
			VALUES (?, ?, ?, ?, 'ASSIGNED', now(), ?)
			""", giveaway, winnerId, String.format("%064d", winnerId), "image-" + winnerId,
			couponExpiresAt == null ? null : Instant.parse(couponExpiresAt).atOffset(ZoneOffset.UTC));
		return winnerId;
	}

	private long insertUser(String name) {
		return database.queryForObject("""
			INSERT INTO users (provider, provider_subject, nickname) VALUES ('google', ?, ?) RETURNING id
			""", Long.class, name + "-" + System.nanoTime(), name);
	}
}
