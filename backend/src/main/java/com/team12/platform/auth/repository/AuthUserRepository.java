package com.team12.platform.auth.repository;

import java.util.Optional;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@Repository
@Profile("api")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class AuthUserRepository {
	private final JdbcClient jdbc;

	public long findOrCreateGoogleUser(String subject, String nickname) {
		return jdbc.sql("""
			INSERT INTO users (provider, provider_subject, nickname)
			VALUES ('google', :subject, :nickname)
			ON CONFLICT (provider, provider_subject) DO NOTHING
			RETURNING id
			""")
			.param("subject", subject)
			.param("nickname", nickname)
			.query(Long.class)
			.optional()
			.orElseGet(() -> findGoogleUserId(subject));
	}

	public Optional<UserAccount> findUser(long id) {
		return jdbc.sql("SELECT id, nickname, provider FROM users WHERE id = :id AND deleted_at IS NULL")
			.param("id", id)
			.query(UserAccount.class)
			.optional();
	}

	public Optional<UserAccount> updateNickname(long id, String nickname) {
		return jdbc.sql("""
			UPDATE users SET nickname = :nickname
			WHERE id = :id AND deleted_at IS NULL
			RETURNING id, nickname, provider
			""")
			.param("id", id)
			.param("nickname", nickname)
			.query(UserAccount.class)
			.optional();
	}

	/**
	 * 탈퇴 대상 행을 잠그고 이미 탈퇴했는지 돌려준다. 행사 생성은 같은 행을 공유 잠금으로 확인하므로, 잠금 뒤 읽은 진행 중 행사
	 * 목록에 동시에 만들어진 행사가 빠지지 않는다.
	 */
	public Optional<Boolean> lockForWithdrawal(long id) {
		return jdbc.sql("SELECT deleted_at IS NOT NULL FROM users WHERE id = :id FOR UPDATE")
			.param("id", id)
			.query(Boolean.class)
			.optional();
	}

	public boolean hostsActiveEvent(long id) {
		return jdbc.sql("""
			SELECT EXISTS (
				SELECT 1 FROM chat_rooms WHERE host_id = :id AND status IN ('SCHEDULED', 'LIVE')
			)
			""")
			.param("id", id)
			.query(Boolean.class)
			.single();
	}

	/** 공급자 식별자를 다시 쓸 수 없는 값으로 바꿔, 같은 Google 계정의 다음 로그인은 새 계정을 만든다. */
	public void anonymize(long id, String nickname) {
		jdbc.sql("""
			UPDATE users
			SET nickname = :nickname, provider_subject = 'withdrawn:' || id, deleted_at = now()
			WHERE id = :id AND deleted_at IS NULL
			""")
			.param("id", id)
			.param("nickname", nickname)
			.update();
	}

	private long findGoogleUserId(String subject) {
		return jdbc.sql("SELECT id FROM users WHERE provider = 'google' AND provider_subject = :subject")
			.param("subject", subject)
			.query(Long.class)
			.single();
	}

	public record UserAccount(long id, String nickname, String provider) {
	}
}
