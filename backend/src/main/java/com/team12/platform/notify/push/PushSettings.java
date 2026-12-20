package com.team12.platform.notify.push;

import java.util.Base64;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * VAPID 키(base64url). 공개키는 P-256 비압축 점 65바이트, 개인키는 32바이트 스칼라다. 개인키는 비밀 설정으로만 넣는다.
 */
@ConfigurationProperties("qkok.push")
public record PushSettings(String vapidPublicKey, String vapidPrivateKey, String subject) {
	public boolean configured() {
		return vapidPublicKey != null && !vapidPublicKey.isBlank() && vapidPrivateKey != null
			&& !vapidPrivateKey.isBlank();
	}

	byte[] publicKeyBytes() {
		return Base64.getUrlDecoder().decode(vapidPublicKey);
	}

	byte[] privateKeyBytes() {
		return Base64.getUrlDecoder().decode(vapidPrivateKey);
	}
}
