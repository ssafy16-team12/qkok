package com.team12.platform.auth.api;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RestController;

@Profile("api")
@ConditionalOnProperty(prefix = "qkok.auth.google", name = "enabled", havingValue = "true")
@RestController
class CsrfController {
	@GetMapping("/api/csrf")
	ResponseEntity<CsrfResponse> token(
		@RequestAttribute("_csrf")
		CsrfToken token) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore())
			.body(new CsrfResponse(token.getHeaderName(), token.getToken()));
	}
}
