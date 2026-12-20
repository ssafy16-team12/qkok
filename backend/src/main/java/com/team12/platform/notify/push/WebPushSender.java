package com.team12.platform.notify.push;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.GeneralSecurityException;
import java.security.interfaces.ECPrivateKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.concurrent.CompletableFuture;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import com.team12.platform.notify.repository.PushSubscriptionRepository.PushSubscription;

/**
 * 구독 하나에 암호화한 메시지를 보낸다. 결과는 HTTP 상태 코드이고, 네트워크 오류와 시간 초과는 {@link #NO_RESPONSE}다.
 */
@Component
@Profile("push")
class WebPushSender {
	static final int NO_RESPONSE = -1;
	static final int GONE = 410;
	private static final Duration TIMEOUT = Duration.ofSeconds(10);
	private static final Duration TOKEN_LIFETIME = Duration.ofHours(12);
	private static final String TIME_TO_LIVE_SECONDS = "86400";

	private final HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
	private final ECPrivateKey privateKey;
	private final byte[] publicKey;
	private final String subject;
	private final PushSettings settings;

	WebPushSender(PushSettings settings) throws GeneralSecurityException {
		// 키가 없으면 PushWorker가 발송을 건너뛴다(로컬 Worker에 push 역할이 기본으로 들어 있어 시작은 막지 않음)
		this.publicKey = settings.configured() ? settings.publicKeyBytes() : null;
		this.privateKey = settings.configured() ? WebPushCrypto.privateKey(settings.privateKeyBytes()) : null;
		this.subject = settings.subject();
		this.settings = settings;
	}

	CompletableFuture<Integer> send(PushSubscription subscription, byte[] message) {
		if (!settings.allowsEndpoint(subscription.endpoint())) {
			// 허용하지 않은 주소로는 보내지 않고 구독을 지운다
			return CompletableFuture.completedFuture(GONE);
		}
		try {
			URI endpoint = URI.create(subscription.endpoint());
			byte[] body = WebPushCrypto.encrypt(message, decode(subscription.p256dh()), decode(subscription.auth()));
			String audience = endpoint.getScheme() + "://" + endpoint.getAuthority();
			String authorization = WebPushCrypto.vapidAuthorization(audience, subject,
				Instant.now().plus(TOKEN_LIFETIME).getEpochSecond(), privateKey, publicKey);
			var request = HttpRequest.newBuilder(endpoint)
				.timeout(TIMEOUT)
				.header("Authorization", authorization)
				.header("Content-Encoding", "aes128gcm")
				.header("Content-Type", "application/octet-stream")
				.header("TTL", TIME_TO_LIVE_SECONDS)
				.POST(HttpRequest.BodyPublishers.ofByteArray(body))
				.build();
			return http.sendAsync(request, HttpResponse.BodyHandlers.discarding())
				.thenApply(HttpResponse::statusCode)
				.exceptionally(failure -> NO_RESPONSE);
		} catch (GeneralSecurityException | IllegalArgumentException e) {
			// 저장된 구독 키가 깨졌으면 그 구독은 다시 보내도 실패한다
			return CompletableFuture.completedFuture(GONE);
		}
	}

	private static byte[] decode(String base64url) {
		return Base64.getUrlDecoder().decode(base64url);
	}
}
