package com.team12.platform.auth.api;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.team12.platform.auth.service.AuthAccountService;
import com.team12.platform.common.security.JwtPrincipal;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@RestController
@Profile("api")
@ConditionalOnProperty(prefix = "qkok.auth.google", name = "enabled", havingValue = "true")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class CurrentUserController {
	private final AuthAccountService accounts;

	@GetMapping("/api/me")
	CurrentUserResponse currentUser(
		@AuthenticationPrincipal
		JwtPrincipal principal) {
		var user = accounts.currentUser(principal.userId()).orElseThrow(AuthErrors::unauthenticated);
		return new CurrentUserResponse(user.id(), user.nickname(), user.provider());
	}
}
