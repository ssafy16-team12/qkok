package com.team12.platform.notify.repository;

import java.time.OffsetDateTime;
import java.util.List;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@Repository
@Profile("api")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class NotificationRepository {
	private final JdbcClient jdbc;

	/**
	 * 본인 알림을 최신순(ID 내림차순)으로 읽는다. Push 구독이나 발송 결과와 관계없이 기록된 알림은 모두 보인다.
	 *
	 * @param before 이 ID보다 작은 알림만. null이면 처음부터
	 */
	public List<NotificationRow> findMine(long userId, Long before, int limit) {
		return jdbc.sql("""
			SELECT id, type, payload::text AS payload, created_at
			FROM notifications
			WHERE user_id = :userId AND (CAST(:before AS BIGINT) IS NULL OR id < :before)
			ORDER BY id DESC
			LIMIT :limit
			""")
			.param("userId", userId)
			.param("before", before)
			.param("limit", limit)
			.query(NotificationRow.class)
			.list();
	}

	public record NotificationRow(long id, String type, String payload, OffsetDateTime createdAt) {
	}
}
