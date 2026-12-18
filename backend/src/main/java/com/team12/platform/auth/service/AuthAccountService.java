package com.team12.platform.auth.service;

import java.util.Optional;

import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.team12.platform.auth.repository.AuthUserRepository;
import com.team12.platform.auth.repository.AuthUserRepository.UserAccount;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@Service
@Profile("api")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class AuthAccountService {
	private static final int MAX_NICKNAME_LENGTH = 50;
	private static final String DEFAULT_NICKNAME = "큐콕 사용자";
	private final AuthUserRepository users;

	@Transactional(isolation = Isolation.READ_COMMITTED)
	public long signInWithGoogle(String subject,
		@Nullable
		String displayName) {
		return users.findOrCreateGoogleUser(subject, nickname(displayName));
	}

	public Optional<UserAccount> currentUser(long id) {
		return users.findUser(id);
	}

	private String nickname(
		@Nullable
		String displayName) {
		if (displayName == null) {
			return DEFAULT_NICKNAME;
		}
		int[] characters = displayName.strip().codePoints()
			.filter(character -> !Character.isISOControl(character))
			.limit(MAX_NICKNAME_LENGTH)
			.toArray();
		String nickname = new String(characters, 0, characters.length).strip();
		return nickname.isEmpty() ? DEFAULT_NICKNAME : nickname;
	}
}
