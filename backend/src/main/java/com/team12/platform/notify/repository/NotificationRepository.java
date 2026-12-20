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
	private static final String SELECT = """
		SELECT n.id, n.type, n.event_id, COALESCE(n.payload, '{}'::jsonb)::text AS payload, n.created_at
		FROM notifications n
		""";

	private final JdbcClient jdbc;

	/**
	 * 본인 알림을 최신순(생성 시각, 같으면 ID 내림차순)으로 읽는다. Push 구독이나 발송 결과와 관계없이 기록된 알림은 모두 보인다.
	 * ID만으로 정렬하지 않는 이유: {@code created_at}은 트랜잭션 시작 시각이라 늦게 커밋된 알림은 ID가 커도 시각이 이를 수 있다.
	 *
	 * @param before 이전 쪽 마지막 알림 ID. 그 알림보다 오래된 것만 읽는다. null이면 처음부터, 내 알림이 아니면 빈 목록
	 */
	public List<NotificationRow> findMine(long userId, Long before, int limit) {
		// 첫 쪽과 다음 쪽을 한 문장(before IS NULL OR ...)으로 합치면 JDBC 공통 실행 계획에서 생성 시각 범위가 인덱스
		// 조건으로 쓰이지 않아 앞쪽 알림을 모두 건너뛰며 읽는다
		var query = before == null
			? jdbc.sql(SELECT + """
				WHERE n.user_id = :userId
				ORDER BY n.created_at DESC, n.id DESC
				LIMIT :limit
				""")
			: jdbc.sql(SELECT + """
				JOIN notifications c ON c.id = :before AND c.user_id = :userId
				WHERE n.user_id = :userId AND (n.created_at, n.id) < (c.created_at, c.id)
				ORDER BY n.created_at DESC, n.id DESC
				LIMIT :limit
				""").param("before", before);
		return query.param("userId", userId)
			.param("limit", limit)
			.query(NotificationRow.class)
			.list();
	}

	/**
	 * @param payload V7 이전 알림처럼 기록된 내용이 없으면 빈 객체
	 */
	public record NotificationRow(long id, String type, long eventId, String payload, OffsetDateTime createdAt) {
	}
}
