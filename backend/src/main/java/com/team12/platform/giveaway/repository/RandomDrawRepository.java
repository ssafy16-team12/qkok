package com.team12.platform.giveaway.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * 랜덤 추첨(SPEC 16.4). DB 상태가 곧 작업 목록이라 Worker가 재시작해도 마감된 경품을 이어서 추첨한다.
 */
@Repository
@Profile("persister")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class RandomDrawRepository {
	private final JdbcClient jdbc;

	/**
	 * {@code afterId}보다 큰 ID부터 마감된 랜덤 경품을 읽는다. 앞쪽 경품이 계속 저장 대기여도 뒤쪽 경품을 차례로 보도록
	 * 호출자가 마지막 ID를 이어서 넘긴다.
	 */
	public List<Long> findClosedRandomIds(long afterId, int limit) {
		return jdbc.sql("""
			SELECT id FROM giveaways
			WHERE type = 'RANDOM' AND status = 'CLOSED' AND id > :afterId
			ORDER BY id LIMIT :limit
			""")
			.param("afterId", afterId)
			.param("limit", limit)
			.query(Long.class)
			.list();
	}

	public Optional<DrawTarget> lock(long giveawayId) {
		return jdbc.sql("""
			SELECT id, chat_room_id, type, status, capacity, cutoff_seq, cutoff_stream_id
			FROM giveaways WHERE id = :giveawayId
			FOR UPDATE
			""")
			.param("giveawayId", giveawayId)
			.query(DrawTarget.class)
			.optional();
	}

	/**
	 * 마감 순번까지 채팅한 고유 사용자를 호스트를 빼고 후보 명단으로 고정한다(사용자 ID 순서로 0부터 번호).
	 *
	 * @return 명단 순서대로의 사용자 ID
	 */
	public List<Long> snapshotEntries(long giveawayId, long roomId, long cutoffSeq) {
		jdbc.sql("""
			INSERT INTO giveaway_entries (giveaway_id, user_id, seq)
			SELECT :giveawayId, u.user_id, (row_number() OVER (ORDER BY u.user_id)) - 1
			FROM (
				SELECT DISTINCT m.user_id
				FROM chat_messages m JOIN chat_rooms r ON r.id = m.chat_room_id
				WHERE m.chat_room_id = :roomId AND m.chat_seq <= :cutoffSeq AND m.user_id <> r.host_id
			) u
			""")
			.param("giveawayId", giveawayId)
			.param("roomId", roomId)
			.param("cutoffSeq", cutoffSeq)
			.update();
		return jdbc.sql("SELECT user_id FROM giveaway_entries WHERE giveaway_id = :giveawayId ORDER BY seq")
			.param("giveawayId", giveawayId)
			.query(Long.class)
			.list();
	}

	public int markDrawn(long giveawayId, int winners) {
		return jdbc.sql("""
			UPDATE giveaways SET winner_count = :winners, status = 'DRAWN'
			WHERE id = :giveawayId AND type = 'RANDOM' AND status = 'CLOSED' AND :winners <= capacity
			""")
			.param("giveawayId", giveawayId)
			.param("winners", winners)
			.update();
	}

	public record DrawTarget(long id, long chatRoomId, String type, String status, int capacity, Long cutoffSeq,
		String cutoffStreamId) {
	}
}
