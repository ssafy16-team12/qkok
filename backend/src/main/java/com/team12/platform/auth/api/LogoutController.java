package com.team12.platform.auth.api;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import com.team12.platform.auth.service.LogoutService;
import com.team12.platform.common.security.JwtPrincipal;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@RestController
@Profile("api")
@ConditionalOnProperty(prefix = "qkok.auth.google", name = "enabled", havingValue = "true")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class LogoutController {
	private final LogoutService service;

	@PostMapping("/api/logout")
	ResponseEntity<Void> logout(
		@AuthenticationPrincipal
		JwtPrincipal principal) {
		service.logout(principal);
		return AuthCookies.clearedNoContent();
	}
}
