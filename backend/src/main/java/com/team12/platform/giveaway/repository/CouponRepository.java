package com.team12.platform.giveaway.repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@Repository
@Profile("api")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class CouponRepository {
	private final JdbcClient jdbc;

	public Set<String> findExistingCodes(Collection<String> codeHashes) {
		if (codeHashes.isEmpty()) {
			return Set.of();
		}
		return Set.copyOf(jdbc.sql("SELECT code FROM coupons WHERE code IN (:codes)")
			.param("codes", codeHashes)
			.query(String.class)
			.list());
	}

	/**
	 * 같은 코드가 이미 있으면 넣지 않는다. 동시에 같은 코드를 등록해도 UNIQUE 제약으로 한 건만 남는다.
	 *
	 * @return 새 쿠폰 ID. 중복 코드이면 비어 있다.
	 */
	public Optional<Long> insertIfCodeAbsent(long giveawayId, String codeHash, String imageKey, Instant expiresAt) {
		return jdbc.sql("""
			INSERT INTO coupons (giveaway_id, code, image_key, status, expires_at)
			VALUES (:giveawayId, :code, :imageKey, 'AVAILABLE', :expiresAt)
			ON CONFLICT (code) DO NOTHING
			RETURNING id
			""")
			.param("giveawayId", giveawayId)
			.param("code", codeHash)
			.param("imageKey", imageKey)
			.param("expiresAt", expiresAt == null ? null : expiresAt.atOffset(ZoneOffset.UTC))
			.query(Long.class)
			.optional();
	}

	/**
	 * 경품별 등록 쿠폰. 배정된 쿠폰은 당첨자 닉네임을 함께 읽고, 화면에 내보내기 전에 서비스에서 마스킹한다.
	 */
	public List<CouponRow> findByGiveaway(long giveawayId) {
		return jdbc.sql("""
			SELECT c.id, c.status, c.expires_at, u.nickname AS winner_nickname
			FROM coupons c
			LEFT JOIN giveaway_winners w ON w.id = c.winner_id
			LEFT JOIN users u ON u.id = w.user_id
			WHERE c.giveaway_id = :giveawayId
			ORDER BY c.id
			""")
			.param("giveawayId", giveawayId)
			.query((row, index) -> new CouponRow(row.getLong("id"), row.getString("status"),
				toInstant(row.getObject("expires_at", OffsetDateTime.class)), row.getString("winner_nickname")))
			.list();
	}

	/**
	 * 배정에 쓸 수 있는 재고: 미배정이고 만료되지 않은 쿠폰 수(SPEC 3.2).
	 */
	public int countAvailable(long giveawayId) {
		return jdbc.sql("""
			SELECT count(*)
			FROM coupons
			WHERE giveaway_id = :giveawayId AND status = 'AVAILABLE'
				AND (expires_at IS NULL OR expires_at > now())
			""")
			.param("giveawayId", giveawayId)
			.query(Integer.class)
			.single();
	}

	public Optional<Long> findGiveawayId(long couponId) {
		return jdbc.sql("SELECT giveaway_id FROM coupons WHERE id = :couponId")
			.param("couponId", couponId)
			.query(Long.class)
			.optional();
	}

	/**
	 * 경품 행을 잠근 뒤 호출한다. 배정과 경합해도 잠근 시점의 상태로 삭제 여부를 판단한다.
	 */
	public Optional<LockedCoupon> lock(long couponId, long giveawayId) {
		return jdbc.sql("""
			SELECT id, status, image_key
			FROM coupons
			WHERE id = :couponId AND giveaway_id = :giveawayId
			FOR UPDATE
			""")
			.param("couponId", couponId)
			.param("giveawayId", giveawayId)
			.query(LockedCoupon.class)
			.optional();
	}

	public boolean deleteAvailable(long couponId) {
		return jdbc.sql("DELETE FROM coupons WHERE id = :couponId AND status = 'AVAILABLE'")
			.param("couponId", couponId)
			.update() == 1;
	}

	private static Instant toInstant(OffsetDateTime value) {
		return value == null ? null : value.toInstant();
	}

	public record CouponRow(long id, String status, Instant expiresAt, String winnerNickname) {
	}

	public record LockedCoupon(long id, String status, String imageKey) {
	}
}
