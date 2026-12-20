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
	 * 본인 알림을 최신순(생성 시각, 같으면 ID 내림차순)으로 읽는다. Push 구독이나 발송 결과와 관계없이 기록된 알림은 모두 보인다.
	 * ID만으로 정렬하지 않는 이유: {@code created_at}은 트랜잭션 시작 시각이라 늦게 커밋된 알림은 ID가 커도 시각이 이를 수 있다.
	 *
	 * @param before 이전 쪽 마지막 알림 ID. 그 알림보다 오래된 것만 읽는다. null이면 처음부터, 내 알림이 아니면 빈 목록
	 */
	public List<NotificationRow> findMine(long userId, Long before, int limit) {
		return jdbc.sql("""
			SELECT n.id, n.type, n.payload::text AS payload, n.created_at
			FROM notifications n
			WHERE n.user_id = :userId
				AND (CAST(:before AS BIGINT) IS NULL OR (n.created_at, n.id) < (
					SELECT c.created_at, c.id FROM notifications c WHERE c.id = :before AND c.user_id = :userId))
			ORDER BY n.created_at DESC, n.id DESC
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
