package com.team12.platform.giveaway.repository;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * Persister 묶음 트랜잭션 안의 선착순 판정(SPEC 16.3).
 */
@Repository
@Profile("persister")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class FirstComeJudgeRepository {
	private final JdbcClient jdbc;

	/**
	 * 준비 중인 행도 함께 잠가 시작 요청과 순서를 맞춘다. 시작이 먼저 커밋되면 {@code OPEN}과 시작 경계를 읽는다.
	 */
	public Optional<ActiveFirstCome> lockActive(long roomId) {
		return jdbc.sql("""
			SELECT id, capacity, winner_count, opens_at, opens_seq, status, coalesce(lineage_id, id) AS lineage_id
			FROM giveaways
			WHERE chat_room_id = :roomId AND type = 'FIRST_COME' AND status IN ('SCHEDULED', 'OPEN')
			FOR UPDATE
			""")
			.param("roomId", roomId)
			.query(ActiveFirstCome.class)
			.optional();
	}

	/** 응모 자격(호스트 제외)은 캐시 없이 같은 트랜잭션에서 읽는다(SPEC 15장). */
	public long findHostId(long roomId) {
		return jdbc.sql("SELECT host_id FROM chat_rooms WHERE id = :roomId")
			.param("roomId", roomId)
			.query(Long.class)
			.single();
	}

	/**
	 * 같은 계열(원래 경품과 장애 뒤 대체 경품)에서 이미 당첨된 사용자. 대체 경품에서 다시 당첨되지 않게 한다(SPEC 16.3).
	 */
	public Set<Long> findLineageWinners(long lineageId, Collection<Long> userIds) {
		if (userIds.isEmpty()) {
			return Set.of();
		}
		return new HashSet<>(jdbc.sql("""
			SELECT w.user_id
			FROM giveaway_winners w
			JOIN giveaways g ON g.id = w.giveaway_id
			WHERE coalesce(g.lineage_id, g.id) = :lineageId AND w.user_id IN (:userIds)
			""")
			.param("lineageId", lineageId)
			.param("userIds", userIds)
			.query(Long.class)
			.list());
	}

	/**
	 * 이번 묶음의 당첨 수를 더하고, 상한에 도달했거나 재고가 없으면 마감한다. 정원을 넘는 갱신은 0행이 되어 호출자가 롤백한다.
	 */
	public int finishBatch(long giveawayId, int winners, boolean close) {
		return jdbc.sql("""
			UPDATE giveaways
			SET winner_count = winner_count + :winners,
				status = CASE WHEN :close THEN 'CLOSED' ELSE 'OPEN' END,
				ended_at = CASE WHEN :close THEN now() ELSE ended_at END
			WHERE id = :giveawayId AND status = 'OPEN' AND winner_count + :winners <= capacity
			""")
			.param("giveawayId", giveawayId)
			.param("winners", winners)
			.param("close", close)
			.update();
	}

	/**
	 * @param lineageId 원래 경품 계열 ID. 대체 경품이 아니면 자기 ID다.
	 */
	public record ActiveFirstCome(long id, int capacity, int winnerCount, OffsetDateTime opensAt, Long opensSeq,
		String status, long lineageId) {
	}
}
