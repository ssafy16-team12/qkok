package com.team12.platform.notify.push;

import java.net.URI;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Locale;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * VAPID 키(base64url). 공개키는 P-256 비압축 점 65바이트, 개인키는 32바이트 스칼라다. 개인키는 비밀 설정으로만 넣는다.
 *
 * @param allowedEndpointHosts 구독 endpoint로 받을 푸시 서비스 호스트. {@code .}으로 시작하면 하위 도메인 전체
 * @param pollInterval 발송 대기 알림을 가져가는 주기
 */
@ConfigurationProperties("qkok.push")
public record PushSettings(String vapidPublicKey, String vapidPrivateKey, String subject,
	List<String> allowedEndpointHosts, Duration pollInterval) {
	private static final String LOOPBACK = "127.0.0.1";

	public PushSettings {
		allowedEndpointHosts = allowedEndpointHosts == null ? List.of() : List.copyOf(allowedEndpointHosts);
		pollInterval = pollInterval == null ? Duration.ofMillis(500) : pollInterval;
	}

	public boolean configured() {
		return vapidPublicKey != null && !vapidPublicKey.isBlank() && vapidPrivateKey != null
			&& !vapidPrivateKey.isBlank();
	}

	/**
	 * 서버가 임의 주소로 요청을 보내지 않도록(SSRF) 허용한 푸시 서비스의 https 주소만 받는다.
	 * http는 허용 목록에 넣은 {@value #LOOPBACK}(테스트용 가짜 푸시 서버)만 받는다.
	 */
	public boolean allowsEndpoint(String endpoint) {
		URI uri;
		try {
			uri = URI.create(endpoint);
		} catch (IllegalArgumentException | NullPointerException e) {
			return false;
		}
		String host = uri.getHost();
		if (host == null || uri.getUserInfo() != null) {
			return false;
		}
		String normalized = host.toLowerCase(Locale.ROOT);
		boolean listed = allowedEndpointHosts.stream().anyMatch(allowed -> allowed.startsWith(".")
			? normalized.endsWith(allowed) : normalized.equals(allowed));
		boolean secure = "https".equals(uri.getScheme()) && uri.getPort() == -1;
		return listed && (secure || "http".equals(uri.getScheme()) && LOOPBACK.equals(normalized));
	}

	byte[] publicKeyBytes() {
		return Base64.getUrlDecoder().decode(vapidPublicKey);
	}

	byte[] privateKeyBytes() {
		return Base64.getUrlDecoder().decode(vapidPrivateKey);
	}
}
