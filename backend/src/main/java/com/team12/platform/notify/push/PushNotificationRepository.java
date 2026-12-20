package com.team12.platform.notify.push;

import java.util.List;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * 발송 대기 알림의 선점과 완료(SPEC 16.9). 완료와 재시도는 내 선점 토큰이 그대로일 때만 반영한다.
 */
@Repository
@Profile("push")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class PushNotificationRepository {
	static final int MAX_ATTEMPTS = 3;

	private final JdbcClient jdbc;

	List<ClaimedNotification> claim(UUID token, int limit) {
		return jdbc.sql("""
			UPDATE notifications
			SET push_attempts = push_attempts + 1, push_claim_token = :token,
				push_lease_until = now() + interval '30 seconds'
			WHERE id IN (SELECT id FROM notifications
				WHERE push_status = 'PENDING' AND due_at <= now()
					AND (push_lease_until IS NULL OR push_lease_until < now())
				ORDER BY due_at
				LIMIT :limit
				FOR UPDATE SKIP LOCKED)
			RETURNING id, user_id, type, payload::text AS payload
			""")
			.param("token", token)
			.param("limit", limit)
			.query(ClaimedNotification.class)
			.list();
	}

	void complete(long id, UUID token, String status) {
		jdbc.sql("""
			UPDATE notifications
			SET push_status = :status, push_claim_token = NULL, push_lease_until = NULL
			WHERE id = :id AND push_claim_token = :token AND push_status = 'PENDING'
			""")
			.param("status", status)
			.param("id", id)
			.param("token", token)
			.update();
	}

	/**
	 * 2^시도 횟수 초 뒤에 다시 보내고, {@value #MAX_ATTEMPTS}번 실패하면 FAILED로 끝낸다.
	 */
	void retryLater(long id, UUID token) {
		jdbc.sql("""
			UPDATE notifications
			SET push_status = CASE WHEN push_attempts >= :maxAttempts THEN 'FAILED' ELSE 'PENDING' END,
				due_at = now() + make_interval(secs => power(2, push_attempts)),
				push_claim_token = NULL, push_lease_until = NULL
			WHERE id = :id AND push_claim_token = :token AND push_status = 'PENDING'
			""")
			.param("maxAttempts", MAX_ATTEMPTS)
			.param("id", id)
			.param("token", token)
			.update();
	}

	record ClaimedNotification(long id, long userId, String type, String payload) {
	}
}
