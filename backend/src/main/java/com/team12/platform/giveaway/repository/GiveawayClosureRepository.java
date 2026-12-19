package com.team12.platform.giveaway.repository;

import java.time.OffsetDateTime;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@Repository
@Profile("api")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class GiveawayClosureRepository {
	private final JdbcClient jdbc;

	public void cancelActive(long roomId, OffsetDateTime endedAt) {
		// 판정이 먼저 마감한 경품은 잠금 대기 후에도 CLOSED 상태를 보존한다.
		jdbc.sql("""
			UPDATE giveaways SET status = 'CANCELLED', ended_at = :endedAt
			WHERE chat_room_id = :roomId AND status IN ('SCHEDULED', 'OPEN')
			""").param("roomId", roomId).param("endedAt", endedAt).update();
	}
}
