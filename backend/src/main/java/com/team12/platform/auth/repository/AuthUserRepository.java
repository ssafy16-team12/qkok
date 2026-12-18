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
		return jdbc.sql("SELECT id, nickname, provider FROM users WHERE id = :id")
			.param("id", id)
			.query(UserAccount.class)
			.optional();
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
