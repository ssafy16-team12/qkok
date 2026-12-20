package com.team12.platform.giveaway.repository;

import java.util.Optional;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * Redis 장애 뒤 경품 복구(OPS-02, SPEC 10.1 7·8단계, 16.12). 잠금 순서는 행사 → 경품(ID 순) → 쿠폰이다.
 */
@Repository
@Profile("redis-recovery")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class GiveawayRecoveryRepository {
	private final JdbcClient jdbc;

	public Optional<Long> findRoomId(long giveawayId) {
		return jdbc.sql("SELECT chat_room_id FROM giveaways WHERE id = :giveawayId")
			.param("giveawayId", giveawayId)
			.query(Long.class)
			.optional();
	}

	/** 행사 종료와 순서를 맞추는 공유 잠금(SPEC 16.11). */
	public String lockRoomStatus(long roomId) {
		return jdbc.sql("SELECT status FROM chat_rooms WHERE id = :roomId FOR SHARE")
			.param("roomId", roomId)
			.query(String.class)
			.single();
	}

	public RecoveryGiveaway lock(long giveawayId) {
		return jdbc.sql("""
			SELECT id, chat_room_id, type, prize_name, capacity, winner_count, status, cutoff_seq, cutoff_stream_id,
				coalesce(lineage_id, id) AS lineage_id
			FROM giveaways WHERE id = :giveawayId
			FOR UPDATE
			""")
			.param("giveawayId", giveawayId)
			.query(RecoveryGiveaway.class)
			.single();
	}

	/** 이미 만든 대체 경품. 원래 경품 ID가 UNIQUE라 하나뿐이다. */
	public Optional<RecoveryGiveaway> lockReplacement(long originalId) {
		return jdbc.sql("""
			SELECT id, chat_room_id, type, prize_name, capacity, winner_count, status, cutoff_seq, cutoff_stream_id,
				coalesce(lineage_id, id) AS lineage_id
			FROM giveaways WHERE replaces_giveaway_id = :originalId
			FOR UPDATE
			""")
			.param("originalId", originalId)
			.query(RecoveryGiveaway.class)
			.optional();
	}

	/** 랜덤 마감 무효: 추첨 전 {@code CLOSED}만 {@code OPEN}으로 되돌리고 마감 경계를 지운다. */
	public int reopenRandom(long giveawayId) {
		return jdbc.sql("""
			UPDATE giveaways SET status = 'OPEN', cutoff_seq = NULL, cutoff_stream_id = NULL, ended_at = NULL
			WHERE id = :giveawayId AND type = 'RANDOM' AND status = 'CLOSED'
			""")
			.param("giveawayId", giveawayId)
			.update();
	}

	/** 진행 중이던 선착순을 닫는다. 확정된 당첨·배정은 그대로 둔다. */
	public int closeFirstCome(long giveawayId) {
		return jdbc.sql("""
			UPDATE giveaways SET status = 'CLOSED', ended_at = now()
			WHERE id = :giveawayId AND type = 'FIRST_COME' AND status = 'OPEN'
			""")
			.param("giveawayId", giveawayId)
			.update();
	}

	/**
	 * 준비 상태의 대체 선착순. 방당 준비·진행 중 선착순은 하나라 원래 경품을 먼저 닫아야 한다.
	 *
	 * @return 새 경품 ID. 다른 준비·진행 중 선착순이 있으면 비어 있다.
	 */
	public Optional<Long> insertReplacement(RecoveryGiveaway original, int capacity) {
		return jdbc.sql("""
			INSERT INTO giveaways (chat_room_id, type, prize_name, capacity, status, replaces_giveaway_id, lineage_id)
			VALUES (:roomId, 'FIRST_COME', :prizeName, :capacity, 'SCHEDULED', :originalId, :lineageId)
			ON CONFLICT (chat_room_id) WHERE type = 'FIRST_COME' AND status IN ('SCHEDULED', 'OPEN') DO NOTHING
			RETURNING id
			""")
			.param("roomId", original.chatRoomId())
			.param("prizeName", original.prizeName())
			.param("capacity", capacity)
			.param("originalId", original.id())
			.param("lineageId", original.lineageId())
			.query(Long.class)
			.optional();
	}

	/**
	 * 유효한 미배정 쿠폰의 경품 연결만 바꾼다(16.12). 배정된 쿠폰·만료 쿠폰·무효 쿠폰은 원래 경품에 남는다. 코드와 이미지는 그대로다.
	 */
	public int moveAvailableCoupons(long fromGiveawayId, long toGiveawayId) {
		return jdbc.sql("""
			UPDATE coupons SET giveaway_id = :toGiveawayId
			WHERE giveaway_id = :fromGiveawayId AND status = 'AVAILABLE' AND winner_id IS NULL
				AND (expires_at IS NULL OR expires_at > clock_timestamp())
			""")
			.param("fromGiveawayId", fromGiveawayId)
			.param("toGiveawayId", toGiveawayId)
			.update();
	}

	public int countAvailableCoupons(long giveawayId) {
		return jdbc.sql("""
			SELECT count(*) FROM coupons
			WHERE giveaway_id = :giveawayId AND status = 'AVAILABLE' AND winner_id IS NULL
				AND (expires_at IS NULL OR expires_at > clock_timestamp())
			""")
			.param("giveawayId", giveawayId)
			.query(Integer.class)
			.single();
	}

	/**
	 * @param lineageId 원래 경품 계열 ID. 대체 경품이 아니면 자기 ID다.
	 */
	public record RecoveryGiveaway(long id, long chatRoomId, String type, String prizeName, int capacity,
		int winnerCount, String status, Long cutoffSeq, String cutoffStreamId, long lineageId) {
	}
}
