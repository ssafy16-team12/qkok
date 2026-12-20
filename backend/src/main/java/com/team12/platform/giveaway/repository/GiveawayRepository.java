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

	/**
	 * 경품을 만들기 전에 행사 행을 공유 잠금한다. 행사 종료(행사 행 {@code FOR NO KEY UPDATE})와 순서를 맞춰,
	 * 종료가 먼저 커밋되면 {@code ENDED}를 읽고 경품 생성이 먼저면 종료가 기다렸다가 새 경품까지 취소한다.
	 * 행사와 경품을 함께 잠그는 경로는 행사 → 경품 순서를 지킨다(SPEC 16.11).
	 */
	public Optional<RoomForGiveaway> lockRoomForGiveaway(long roomId) {
		return jdbc.sql("""
			SELECT host_id, status FROM chat_rooms
			WHERE id = :roomId
			FOR SHARE
			""")
			.param("roomId", roomId)
			.query(RoomForGiveaway.class)
			.optional();
	}

	/**
	 * 방당 준비·진행 중 선착순은 하나다. 부분 UNIQUE 인덱스({@code uk_giveaways_one_active_first_come})가 동시 요청에서도
	 * 한 건만 남긴다.
	 *
	 * @return 새 경품 ID. 이미 준비·진행 중인 선착순이 있으면 비어 있다.
	 */
	public Optional<Long> insertScheduledFirstCome(long roomId, String prizeName, int capacity) {
		return jdbc.sql("""
			INSERT INTO giveaways (chat_room_id, type, prize_name, capacity, status)
			VALUES (:roomId, 'FIRST_COME', :prizeName, :capacity, 'SCHEDULED')
			ON CONFLICT (chat_room_id) WHERE type = 'FIRST_COME' AND status IN ('SCHEDULED', 'OPEN') DO NOTHING
			RETURNING id
			""")
			.param("roomId", roomId)
			.param("prizeName", prizeName)
			.param("capacity", capacity)
			.query(Long.class)
			.optional();
	}

	/**
	 * 랜덤 경품은 만들 때부터 응모를 받는 {@code OPEN}이다. 행사당 개수 제한은 없다.
	 * 마감 경계({@code cutoff_seq})는 마감(PRIZE-08)에서 기록한다.
	 */
	public long insertOpenRandom(long roomId, String prizeName, int capacity) {
		return jdbc.sql("""
			INSERT INTO giveaways (chat_room_id, type, prize_name, capacity, status)
			VALUES (:roomId, 'RANDOM', :prizeName, :capacity, 'OPEN')
			RETURNING id
			""")
			.param("roomId", roomId)
			.param("prizeName", prizeName)
			.param("capacity", capacity)
			.query(Long.class)
			.single();
	}

	public Optional<Long> findRoomId(long giveawayId) {
		return jdbc.sql("SELECT chat_room_id FROM giveaways WHERE id = :giveawayId")
			.param("giveawayId", giveawayId)
			.query(Long.class)
			.optional();
	}

	/**
	 * 시작·마감 전에 경품 행을 잠근다. Persister 판정과 같은 행을 잠가 시작 경계 앞뒤의 판정 순서를 맞춘다.
	 * 행사 행은 호출자가 먼저 잠근다(행사 → 경품).
	 */
	public Optional<LockedGiveaway> lock(long giveawayId) {
		return jdbc.sql("""
			SELECT id, chat_room_id, type, status, opens_at, cutoff_seq, cutoff_stream_id
			FROM giveaways WHERE id = :giveawayId
			FOR UPDATE
			""")
			.param("giveawayId", giveawayId)
			.query(LockedGiveaway.class)
			.optional();
	}

	/**
	 * 배정할 수 있는 재고: 미배정이고 만료되지 않은 쿠폰 수. 경품 행을 잠근 뒤 읽으면 시작·판정과 같은 값을 본다.
	 */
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

	public void markOpened(long giveawayId, OffsetDateTime opensAt, long opensSeq) {
		int updated = jdbc.sql("""
			UPDATE giveaways SET status = 'OPEN', opens_at = :opensAt, opens_seq = :opensSeq
			WHERE id = :giveawayId AND type = 'FIRST_COME' AND status = 'SCHEDULED'
			""")
			.param("giveawayId", giveawayId)
			.param("opensAt", opensAt)
			.param("opensSeq", opensSeq)
			.update();
		if (updated != 1) {
			throw new IllegalStateException("잠근 선착순 경품을 시작하지 못했습니다.");
		}
	}

	public void markClosed(long giveawayId, long cutoffSeq, String cutoffStreamId) {
		int updated = jdbc.sql("""
			UPDATE giveaways
			SET status = 'CLOSED', cutoff_seq = :cutoffSeq, cutoff_stream_id = :cutoffStreamId, ended_at = now()
			WHERE id = :giveawayId AND type = 'RANDOM' AND status = 'OPEN'
			""")
			.param("giveawayId", giveawayId)
			.param("cutoffSeq", cutoffSeq)
			.param("cutoffStreamId", cutoffStreamId)
			.update();
		if (updated != 1) {
			throw new IllegalStateException("잠근 랜덤 경품을 마감하지 못했습니다.");
		}
	}

	/**
	 * 행사의 경품 카드(PRIZE-04). 배정할 수 있는 재고를 함께 읽는다.
	 */
	public List<GiveawayCard> findCards(long roomId) {
		return jdbc.sql("""
			SELECT g.id, g.type, g.prize_name, g.capacity, g.winner_count, g.status, g.opens_at,
				(SELECT count(*) FROM coupons c
				WHERE c.giveaway_id = g.id AND c.status = 'AVAILABLE' AND c.winner_id IS NULL
					AND (c.expires_at IS NULL OR c.expires_at > now())) AS available_coupons
			FROM giveaways g
			WHERE g.chat_room_id = :roomId
			ORDER BY g.id
			""")
			.param("roomId", roomId)
			.query(GiveawayCard.class)
			.list();
	}

	public record LockedGiveaway(long id, long chatRoomId, String type, String status, OffsetDateTime opensAt,
		Long cutoffSeq, String cutoffStreamId) {
	}

	public record GiveawayCard(long id, String type, String prizeName, int capacity, int winnerCount, String status,
		OffsetDateTime opensAt, int availableCoupons) {
	}

	public record RoomForGiveaway(long hostId, String status) {
	}

	public record GiveawayOwnership(long id, String type, String status, long hostId) {
		public boolean firstComeInProgress() {
			return "FIRST_COME".equals(type) && "OPEN".equals(status);
		}
	}
}
