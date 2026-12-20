package com.team12.platform.giveaway.repository;

import java.util.List;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * 행사 현황판(RES-01). 경품과 당첨자를 한 번에 읽는다. 쿠폰 코드·이미지·사용자 ID는 읽지 않는다.
 */
@Repository
@Profile("api")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class BoardRepository {
	private final JdbcClient jdbc;

	/**
	 * @return 경품 ID 순, 같은 경품 안에서는 당첨 순위 순. 당첨자가 없는 경품은 당첨자 칸이 비어 있는 행 하나다.
	 */
	public List<BoardRow> findBoard(long roomId) {
		return jdbc.sql("""
			SELECT g.id AS giveaway_id, g.prize_name, g.type, g.status AS giveaway_status,
				w.win_rank, w.status AS winner_status, u.nickname
			FROM giveaways g
			LEFT JOIN giveaway_winners w ON w.giveaway_id = g.id
			LEFT JOIN users u ON u.id = w.user_id
			WHERE g.chat_room_id = :roomId
			ORDER BY g.id, w.win_rank
			""")
			.param("roomId", roomId)
			.query(BoardRow.class)
			.list();
	}

	public record BoardRow(long giveawayId, String prizeName, String type, String giveawayStatus, Integer winRank,
		String winnerStatus, String nickname) {
	}
}
