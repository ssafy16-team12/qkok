package com.team12.platform.giveaway.repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@Repository
@Profile("api")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class GiveawayWinnerRepository {
	private final JdbcClient jdbc;

	/**
	 * 본인의 {@code ASSIGNED} 당첨만 {@code CLAIMED}로 바꾼다. 동시 요청은 행 잠금 뒤 조건을 다시 평가하므로 한 건만 갱신된다.
	 *
	 * @return 이번 요청으로 저장한 수령 시각. 갱신된 행이 없으면 비어 있다.
	 */
	public Optional<Instant> claim(long winnerId, long userId) {
		return jdbc.sql("""
			UPDATE giveaway_winners
			SET status = 'CLAIMED', claimed_at = now()
			WHERE id = :winnerId AND user_id = :userId AND status = 'ASSIGNED'
			RETURNING claimed_at
			""")
			.param("winnerId", winnerId)
			.param("userId", userId)
			.query((row, index) -> row.getObject("claimed_at", OffsetDateTime.class).toInstant())
			.optional();
	}

	public Optional<WinnerClaimState> findClaimState(long winnerId, long userId) {
		return jdbc.sql("""
			SELECT status, claimed_at
			FROM giveaway_winners
			WHERE id = :winnerId AND user_id = :userId
			""")
			.param("winnerId", winnerId)
			.param("userId", userId)
			.query((row, index) -> {
				return new WinnerClaimState(row.getString("status"),
					toInstant(row.getObject("claimed_at", OffsetDateTime.class)));
			})
			.optional();
	}

	/**
	 * 본인 당첨만 최근 순으로 읽는다. {@code roomId}가 있으면 그 행사의 당첨만 읽는다.
	 */
	public List<WinSummary> findWins(long userId, Long roomId) {
		String roomFilter = roomId == null ? "" : "AND g.chat_room_id = :roomId";
		var statement = jdbc.sql("""
			SELECT w.id AS winner_id, r.title AS event_title, g.prize_name, w.win_rank, w.status,
				c.expires_at AS coupon_expires_at
			FROM giveaway_winners w
			JOIN giveaways g ON g.id = w.giveaway_id
			JOIN chat_rooms r ON r.id = g.chat_room_id
			LEFT JOIN coupons c ON c.winner_id = w.id
			WHERE w.user_id = :userId %s
			ORDER BY w.filled_at DESC, w.id DESC
			""".formatted(roomFilter))
			.param("userId", userId);
		if (roomId != null) {
			statement = statement.param("roomId", roomId);
		}
		return statement
			.query((row, index) -> new WinSummary(row.getLong("winner_id"), row.getString("event_title"),
				row.getString("prize_name"), row.getInt("win_rank"), row.getString("status"),
				toInstant(row.getObject("coupon_expires_at", OffsetDateTime.class))))
			.list();
	}

	/**
	 * 본인 당첨에 배정된 쿠폰의 원본 위치를 읽는다. 다른 사용자의 당첨이면 비어 있다.
	 */
	public Optional<WinnerCouponImage> findCouponImage(long winnerId, long userId) {
		return jdbc.sql("""
			SELECT w.status AS winner_status, c.image_key, c.expires_at
			FROM giveaway_winners w
			LEFT JOIN coupons c ON c.winner_id = w.id AND c.status = 'ASSIGNED'
			WHERE w.id = :winnerId AND w.user_id = :userId
			""")
			.param("winnerId", winnerId)
			.param("userId", userId)
			.query((row, index) -> new WinnerCouponImage(row.getString("winner_status"), row.getString("image_key"),
				toInstant(row.getObject("expires_at", OffsetDateTime.class))))
			.optional();
	}

	private static Instant toInstant(OffsetDateTime value) {
		return value == null ? null : value.toInstant();
	}

	public record WinSummary(long winnerId, String eventTitle, String prizeName, int winRank, String status,
		Instant couponExpiresAt) {
	}

	public record WinnerCouponImage(String winnerStatus, String imageKey, Instant expiresAt) {
	}

	public record WinnerClaimState(String status, Instant claimedAt) {
	}
}
