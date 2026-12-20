package com.team12.platform.giveaway.repository;

import java.time.OffsetDateTime;
import java.util.Optional;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * 당첨 확정과 쿠폰 지급(SPEC 16.5). 호출자는 경품 행을 먼저 잠근 트랜잭션 안에서 호출한다(경품 → 당첨자 → 쿠폰 순서).
 */
@Repository
@Profile("persister")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class CouponAwardRepository {
	private final JdbcClient jdbc;

	/**
	 * 지금 배정할 수 있는 재고: 미배정이고 만료되지 않은 쿠폰 수.
	 * 만료는 트랜잭션 시작 시각({@code now()})이 아니라 실제 확인 시각({@code clock_timestamp()})으로 판단한다.
	 * 잠금을 기다리거나 앞선 당첨자를 처리하는 사이 만료된 쿠폰을 재고로 세지 않기 위해서다.
	 */
	public int countAvailable(long giveawayId) {
		return jdbc.sql("""
			SELECT count(*) FROM coupons
			WHERE giveaway_id = :giveawayId AND status = 'AVAILABLE' AND winner_id IS NULL
				AND (expires_at IS NULL OR expires_at > clock_timestamp())
			""")
			.param("giveawayId", giveawayId)
			.query(Integer.class)
			.single();
	}

	public long insertWinner(long giveawayId, long userId, int rank) {
		return jdbc.sql("""
			INSERT INTO giveaway_winners (giveaway_id, user_id, win_rank, status)
			VALUES (:giveawayId, :userId, :rank, 'ASSIGNED')
			RETURNING id
			""")
			.param("giveawayId", giveawayId)
			.param("userId", userId)
			.param("rank", rank)
			.query(Long.class)
			.single();
	}

	/**
	 * 배정할 쿠폰 한 장을 등록 순서대로 잠근다. 경품 행 잠금이 직렬화하므로 {@code SKIP LOCKED}는 쓰지 않는다.
	 * 만료는 배정 시각({@code awardAt})으로 판단한다.
	 */
	public Optional<Long> lockNextCoupon(long giveawayId, OffsetDateTime awardAt) {
		return jdbc.sql("""
			SELECT id FROM coupons
			WHERE giveaway_id = :giveawayId AND status = 'AVAILABLE' AND winner_id IS NULL
				AND (expires_at IS NULL OR expires_at > :awardAt)
			ORDER BY id
			LIMIT 1
			FOR UPDATE
			""")
			.param("giveawayId", giveawayId)
			.param("awardAt", awardAt)
			.query(Long.class)
			.optional();
	}

	/**
	 * 배정 시각. 트랜잭션 시작 시각이 아닌 실제 현재 시각이다.
	 */
	public OffsetDateTime currentTime() {
		return jdbc.sql("SELECT clock_timestamp()").query(OffsetDateTime.class).single();
	}

	public int assignCoupon(long couponId, long giveawayId, long winnerId, OffsetDateTime awardAt) {
		return jdbc.sql("""
			UPDATE coupons SET status = 'ASSIGNED', winner_id = :winnerId, assigned_at = :awardAt
			WHERE id = :couponId AND giveaway_id = :giveawayId AND status = 'AVAILABLE' AND winner_id IS NULL
			""")
			.param("couponId", couponId)
			.param("giveawayId", giveawayId)
			.param("winnerId", winnerId)
			.param("awardAt", awardAt)
			.update();
	}

	/**
	 * 당첨({@code WON}, 참조: 당첨 ID)과 지급({@code COUPON_ASSIGNED}, 참조: 쿠폰 ID) 알림을 같은 트랜잭션에 기록한다.
	 * 바로 Web Push 발송 대상({@code PENDING}, 지금 발송)이 되며, 내용은 SPEC 8.3 알림 종류별 payload다. 쿠폰 코드·이미지는
	 * 담지 않는다.
	 *
	 * @return 기록한 알림 수(2)
	 */
	public int insertWinNotifications(long roomId, long giveawayId, long userId, long winnerId, int winRank,
		long couponId) {
		return jdbc.sql("""
			INSERT INTO notifications (user_id, event_id, type, ref_id, payload, due_at, push_status)
			SELECT :userId, r.id, n.type, n.ref_id, n.payload, statement_timestamp(), 'PENDING'
			FROM chat_rooms r
			JOIN giveaways g ON g.chat_room_id = r.id AND g.id = :giveawayId
			CROSS JOIN LATERAL (VALUES
				('WON', CAST(:winnerId AS BIGINT), jsonb_build_object('eventId', r.id, 'eventTitle', r.title,
					'giveawayId', g.id, 'prizeName', g.prize_name, 'winRank', CAST(:winRank AS INT),
					'winnerId', CAST(:winnerId AS BIGINT))),
				('COUPON_ASSIGNED', CAST(:couponId AS BIGINT), jsonb_build_object('eventId', r.id,
					'giveawayId', g.id, 'winnerId', CAST(:winnerId AS BIGINT), 'prizeName', g.prize_name))
			) AS n(type, ref_id, payload)
			WHERE r.id = :roomId
			""")
			.param("roomId", roomId)
			.param("giveawayId", giveawayId)
			.param("userId", userId)
			.param("winnerId", winnerId)
			.param("winRank", winRank)
			.param("couponId", couponId)
			.update();
	}
}
