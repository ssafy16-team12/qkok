package com.team12.platform.giveaway.repository;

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

	public record GiveawayOwnership(long id, String type, String status, long hostId) {
		public boolean firstComeInProgress() {
			return "FIRST_COME".equals(type) && "OPEN".equals(status);
		}
	}
}
