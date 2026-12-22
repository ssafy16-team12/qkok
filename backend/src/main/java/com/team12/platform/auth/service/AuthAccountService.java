package com.team12.platform.auth.service;

import java.util.Optional;

import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.team12.platform.auth.repository.AuthUserRepository;
import com.team12.platform.auth.repository.AuthUserRepository.UserAccount;
import com.team12.platform.notify.repository.PushSubscriptionRepository;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@Service
@Profile("api")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class AuthAccountService {
	private static final int MAX_NICKNAME_LENGTH = 50;
	private static final String DEFAULT_NICKNAME = "큐콕 사용자";
	private static final String WITHDRAWN_NICKNAME = "탈퇴한 사용자";
	private static final int MIN_EDITED_NICKNAME_LENGTH = 2;
	private static final int MAX_EDITED_NICKNAME_LENGTH = 20;
	private final AuthUserRepository users;
	private final PushSubscriptionRepository pushSubscriptions;

	@Transactional(isolation = Isolation.READ_COMMITTED)
	public long signInWithGoogle(String subject,
		@Nullable
		String displayName) {
		return users.findOrCreateGoogleUser(subject, nickname(displayName));
	}

	public Optional<UserAccount> currentUser(long id) {
		return users.findUser(id);
	}

	/**
	 * 앞뒤 공백을 뺀 2~20자(코드 포인트 기준)만 받는다(AUTH-09). 탈퇴했거나 없는 사용자면 빈 값을 돌려준다.
	 *
	 * @throws InvalidNicknameException 길이가 범위를 벗어나거나 제어 문자가 있는 경우
	 */
	public Optional<UserAccount> updateNickname(long id,
		@Nullable
		String requested) {
		String nickname = requested == null ? "" : requested.strip();
		int length = nickname.codePointCount(0, nickname.length());
		if (length < MIN_EDITED_NICKNAME_LENGTH || length > MAX_EDITED_NICKNAME_LENGTH
			|| nickname.codePoints().anyMatch(Character::isISOControl)) {
			throw new InvalidNicknameException();
		}
		return users.updateNickname(id, nickname);
	}

	/**
	 * 사용자 행을 익명화하고 웹 푸시 구독을 지운다. 행사·참여·채팅·당첨·쿠폰 행은 현황판 보존(SPEC 18장)을 위해 남긴다.
	 *
	 * @return 이번 요청으로 탈퇴했으면 {@code WITHDRAWN}, 이미 탈퇴한 계정이면 {@code ALREADY_WITHDRAWN}, 없으면 {@code NOT_FOUND}
	 * @throws ActiveHostedEventException 호스트로 있는 행사가 예정·진행 중인 경우
	 */
	@Transactional(isolation = Isolation.READ_COMMITTED)
	public Withdrawal withdraw(long id) {
		var withdrawn = users.lockForWithdrawal(id);
		if (withdrawn.isEmpty()) {
			return Withdrawal.NOT_FOUND;
		}
		if (withdrawn.get()) {
			return Withdrawal.ALREADY_WITHDRAWN;
		}
		if (users.hostsActiveEvent(id)) {
			throw new ActiveHostedEventException();
		}
		users.anonymize(id, WITHDRAWN_NICKNAME);
		pushSubscriptions.deleteByUser(id);
		return Withdrawal.WITHDRAWN;
	}

	public enum Withdrawal {
		WITHDRAWN, ALREADY_WITHDRAWN, NOT_FOUND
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
