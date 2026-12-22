package com.team12.platform.auth.api;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.team12.platform.auth.service.ActiveHostedEventException;
import com.team12.platform.auth.service.AuthAccountService;
import com.team12.platform.auth.service.InvalidNicknameException;
import com.team12.platform.auth.service.WithdrawalService;
import com.team12.platform.common.exception.ApiException;
import com.team12.platform.common.security.JwtPrincipal;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@RestController
@Profile("api")
@ConditionalOnProperty(prefix = "qkok.auth.google", name = "enabled", havingValue = "true")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class CurrentUserController {
	private final AuthAccountService accounts;
	private final WithdrawalService withdrawals;

	@GetMapping("/api/me")
	CurrentUserResponse currentUser(
		@AuthenticationPrincipal
		JwtPrincipal principal) {
		var user = accounts.currentUser(principal.userId()).orElseThrow(AuthErrors::unauthenticated);
		return new CurrentUserResponse(user.id(), user.nickname(), user.provider());
	}

	/** 경로에 사용자 ID를 받지 않아 JWT의 본인 닉네임만 바꾼다(AUTH-09). */
	@PatchMapping("/api/me")
	NicknameResponse updateNickname(
		@AuthenticationPrincipal
		JwtPrincipal principal,
		@RequestBody
		UpdateNicknameRequest request) {
		try {
			var user = accounts.updateNickname(principal.userId(), request.nickname())
				.orElseThrow(AuthErrors::unauthenticated);
			return new NicknameResponse(user.id(), user.nickname());
		} catch (InvalidNicknameException ex) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "nickname 필드는 2자 이상 20자 이하여야 합니다.");
		}
	}

	@DeleteMapping("/api/me")
	ResponseEntity<Void> withdraw(
		@AuthenticationPrincipal
		JwtPrincipal principal) {
		try {
			withdrawals.withdraw(principal);
		} catch (ActiveHostedEventException ex) {
			throw new ApiException(HttpStatus.CONFLICT, "ACTIVE_HOSTED_EVENT", ex.getMessage());
		}
		return AuthCookies.clearedNoContent();
	}
}
