package com.team12.platform.notify.api;

import java.util.Base64;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.team12.platform.common.exception.ApiException;
import com.team12.platform.common.security.JwtPrincipal;
import com.team12.platform.notify.push.PushSettings;
import com.team12.platform.notify.repository.PushSubscriptionRepository;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@RestController
@Profile("api")
@EnableConfigurationProperties(PushSettings.class)
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class PushController {
	private static final int MAX_ENDPOINT_LENGTH = 2048;
	private static final int PUBLIC_KEY_LENGTH = 65;
	private static final int AUTH_SECRET_LENGTH = 16;

	private final PushSettings settings;
	private final PushSubscriptionRepository subscriptions;

	@GetMapping("/api/push/vapid-public-key")
	VapidPublicKeyResponse vapidPublicKey() {
		if (!settings.configured()) {
			throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "PUSH_UNAVAILABLE", "알림 설정이 준비되지 않았습니다.");
		}
		return new VapidPublicKeyResponse(settings.vapidPublicKey());
	}

	@PostMapping("/api/push/subscriptions")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void subscribe(
		@AuthenticationPrincipal
		JwtPrincipal principal,
		@RequestBody
		PushSubscriptionRequest request) {
		if (request == null || request.keys() == null || !validEndpoint(request.endpoint())
			|| decodedLength(request.keys().p256dh()) != PUBLIC_KEY_LENGTH
			|| decodedLength(request.keys().auth()) != AUTH_SECRET_LENGTH) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "구독 정보를 확인해 주세요.");
		}
		subscriptions.upsert(principal.userId(), request.endpoint(), request.keys().p256dh(), request.keys().auth());
	}

	private static boolean validEndpoint(String endpoint) {
		return endpoint != null && endpoint.startsWith("https://") && endpoint.length() <= MAX_ENDPOINT_LENGTH;
	}

	private static int decodedLength(String base64url) {
		if (base64url == null) {
			return -1;
		}
		try {
			return Base64.getUrlDecoder().decode(base64url).length;
		} catch (IllegalArgumentException e) {
			return -1;
		}
	}

	record VapidPublicKeyResponse(String publicKey) {
	}

	record PushSubscriptionRequest(String endpoint, Keys keys) {
		record Keys(String p256dh, String auth) {
		}
	}
}
