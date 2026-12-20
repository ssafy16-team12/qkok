package com.team12.platform.giveaway.repository;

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
public class GiveawayRepository {
	private final JdbcClient jdbc;

	/**
	 * 쿠폰 등록·삭제 전에 경품 행을 잠근다. 경품 → 당첨자 → 쿠폰 잠금 순서(SPEC 9.6)의 첫 단계이며,
	 * 선착순 시작·판정과 같은 행을 잠가 진행 중 선착순의 쿠폰 변경을 막는다. 트랜잭션 안에서 호출해야 한다.
	 */
	public Optional<GiveawayOwnership> lockForCouponChange(long giveawayId) {
		return jdbc.sql("""
			SELECT g.id, g.type, g.status, r.host_id
			FROM giveaways g
			JOIN chat_rooms r ON r.id = g.chat_room_id
			WHERE g.id = :giveawayId
			FOR NO KEY UPDATE OF g
			""")
			.param("giveawayId", giveawayId)
			.query(GiveawayOwnership.class)
			.optional();
	}

	public Optional<GiveawayOwnership> findOwnership(long giveawayId) {
		return jdbc.sql("""
			SELECT g.id, g.type, g.status, r.host_id
			FROM giveaways g
			JOIN chat_rooms r ON r.id = g.chat_room_id
			WHERE g.id = :giveawayId
			""")
			.param("giveawayId", giveawayId)
			.query(GiveawayOwnership.class)
			.optional();
	}

	/** 진행 중인 선착순만 재고를 조회한다. 재고로 정원을 제한하지 않는 경품은 availableCount가 null이다. */
	public List<ActiveGiveawayRow> findActiveByRoom(long roomId) {
		return jdbc.sql("""
			SELECT g.id, g.type, g.prize_name, g.capacity, g.winner_count, g.status, g.opens_at,
				CASE WHEN g.type = 'FIRST_COME' AND g.status = 'OPEN' THEN (
					SELECT count(*) FROM coupons c WHERE c.giveaway_id = g.id AND %s
				) END AS available_count
			FROM giveaways g
			WHERE g.chat_room_id = :roomId AND g.status IN ('SCHEDULED', 'OPEN')
			ORDER BY g.id
			""".formatted(CouponRepository.AVAILABLE_STOCK))
			.param("roomId", roomId)
			.query(ActiveGiveawayRow.class)
			.list();
	}

	public record ActiveGiveawayRow(long id, String type, String prizeName, int capacity, int winnerCount,
		String status, OffsetDateTime opensAt, Long availableCount) {
	}

	public record GiveawayOwnership(long id, String type, String status, long hostId) {
		public boolean firstComeInProgress() {
			return "FIRST_COME".equals(type) && "OPEN".equals(status);
		}
	}
}
