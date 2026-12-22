package com.team12.platform.notify.repository;

import java.util.List;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@Repository
@Profile({"api", "push"})
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class PushSubscriptionRepository {
	private final JdbcClient jdbc;

	/**
	 * 같은 브라우저(endpoint)는 한 행만 둔다. 다른 사용자가 같은 브라우저로 로그인해 등록하면 그 사용자로 바뀐다.
	 */
	public void upsert(long userId, String endpoint, String p256dh, String auth) {
		jdbc.sql("""
			INSERT INTO push_subscriptions (user_id, endpoint, p256dh, auth)
			VALUES (:userId, :endpoint, :p256dh, :auth)
			ON CONFLICT (endpoint) DO UPDATE
			SET user_id = EXCLUDED.user_id, p256dh = EXCLUDED.p256dh, auth = EXCLUDED.auth
			""")
			.param("userId", userId)
			.param("endpoint", endpoint)
			.param("p256dh", p256dh)
			.param("auth", auth)
			.update();
	}

	public List<PushSubscription> findByUser(long userId) {
		return jdbc.sql("SELECT id, endpoint, p256dh, auth FROM push_subscriptions WHERE user_id = :userId")
			.param("userId", userId)
			.query(PushSubscription.class)
			.list();
	}

	/**
	 * 보낼 때 읽은 구독이 그대로일 때만 지운다. 그사이 같은 브라우저가 다른 계정이나 새 키로 다시 등록했으면 늦게 온
	 * 404/410은 새 구독과 관계없으므로 남긴다.
	 */
	public void deleteIfUnchanged(PushSubscription sent, long userId) {
		jdbc.sql("""
			DELETE FROM push_subscriptions
			WHERE id = :id AND user_id = :userId AND endpoint = :endpoint AND p256dh = :p256dh AND auth = :auth
			""")
			.param("id", sent.id())
			.param("userId", userId)
			.param("endpoint", sent.endpoint())
			.param("p256dh", sent.p256dh())
			.param("auth", sent.auth())
			.update();
	}

	/** 회원 탈퇴 시 그 사용자의 모든 브라우저 구독을 지운다. */
	public void deleteByUser(long userId) {
		jdbc.sql("DELETE FROM push_subscriptions WHERE user_id = :userId").param("userId", userId).update();
	}

	public void markSuccess(long id) {
		jdbc.sql("UPDATE push_subscriptions SET last_success_at = now() WHERE id = :id").param("id", id).update();
	}

	public record PushSubscription(long id, String endpoint, String p256dh, String auth) {
	}
}
