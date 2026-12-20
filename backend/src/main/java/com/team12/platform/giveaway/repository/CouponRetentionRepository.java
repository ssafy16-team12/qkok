package com.team12.platform.giveaway.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * SPEC 18장의 쿠폰 이미지 보관 기한 판정. 다른 작업이 잡은 행은 기다리지 않고 건너뛴 뒤 다음 주기에 다시 본다.
 */
@Repository
@Profile("persister")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class CouponRetentionRepository {
	/**
	 * 행사 종료 7일이 지난 미배정 쿠폰이 남은 경품. 마감 뒤 추첨을 기다리는 랜덤 경품({@code RANDOM}·{@code CLOSED})은
	 * 추첨이 쓸 재고이므로 제외한다.
	 */
	private static final String EXPIRED_UNASSIGNED = """
		FROM coupons c
		JOIN giveaways g ON g.id = c.giveaway_id
		JOIN chat_rooms r ON r.id = g.chat_room_id
		WHERE c.status = 'AVAILABLE' AND r.status = 'ENDED' AND r.ended_at < now() - interval '7 days'
			AND NOT (g.type = 'RANDOM' AND g.status = 'CLOSED')
		""";

	private final JdbcClient jdbc;

	public List<Long> findGiveawaysWithExpiredUnassigned(int limit) {
		return jdbc.sql("SELECT DISTINCT c.giveaway_id " + EXPIRED_UNASSIGNED + " ORDER BY c.giveaway_id LIMIT :limit")
			.param("limit", limit)
			.query(Long.class)
			.list();
	}

	/**
	 * 쿠폰을 바꾸기 전에 경품 행부터 잠근다(SPEC 9.6 잠금 순서). 다른 트랜잭션이 잡고 있으면 비어 있다.
	 */
	public Optional<Long> tryLockGiveaway(long giveawayId) {
		return jdbc.sql("""
			SELECT id FROM giveaways
			WHERE id = :giveawayId AND NOT (type = 'RANDOM' AND status = 'CLOSED')
			FOR NO KEY UPDATE SKIP LOCKED
			""")
			.param("giveawayId", giveawayId)
			.query(Long.class)
			.optional();
	}

	public List<StoredImage> lockExpiredUnassigned(long giveawayId, int limit) {
		return jdbc.sql("SELECT c.id, c.image_key " + EXPIRED_UNASSIGNED + """
				AND c.giveaway_id = :giveawayId
			ORDER BY c.id
			LIMIT :limit
			FOR UPDATE OF c SKIP LOCKED
			""")
			.param("giveawayId", giveawayId)
			.param("limit", limit)
			.query(StoredImage.class)
			.list();
	}

	public int voidUnassigned(Collection<Long> couponIds) {
		return jdbc.sql("""
			UPDATE coupons SET status = 'VOID', image_key = NULL
			WHERE id IN (:ids) AND status = 'AVAILABLE'
			""")
			.param("ids", couponIds)
			.update();
	}

	/**
	 * 배정된 쿠폰 중 만료일 30일 뒤, 만료일이 없으면 행사 종료 1년 뒤가 지난 이미지.
	 */
	public List<StoredImage> lockExpiredAssigned(int limit) {
		return jdbc.sql("""
			SELECT c.id, c.image_key
			FROM coupons c
			JOIN giveaways g ON g.id = c.giveaway_id
			JOIN chat_rooms r ON r.id = g.chat_room_id
			WHERE c.status = 'ASSIGNED' AND c.image_key IS NOT NULL
				AND ((c.expires_at IS NOT NULL AND c.expires_at < now() - interval '30 days')
					OR (c.expires_at IS NULL AND r.status = 'ENDED' AND r.ended_at < now() - interval '1 year'))
			ORDER BY c.id
			LIMIT :limit
			FOR UPDATE OF c SKIP LOCKED
			""")
			.param("limit", limit)
			.query(StoredImage.class)
			.list();
	}

	public int clearAssignedImages(Collection<Long> couponIds) {
		return jdbc.sql("""
			UPDATE coupons SET image_key = NULL
			WHERE id IN (:ids) AND status = 'ASSIGNED'
			""")
			.param("ids", couponIds)
			.update();
	}

	public record StoredImage(long id, String imageKey) {
	}
}
