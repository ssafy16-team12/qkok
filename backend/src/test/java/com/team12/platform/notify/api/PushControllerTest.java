package com.team12.platform.notify.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.team12.platform.common.exception.ApiException;
import com.team12.platform.common.security.JwtPrincipal;
import com.team12.platform.notify.api.PushController.PushSubscriptionRequest;
import com.team12.platform.notify.push.PushSettings;
import com.team12.platform.notify.repository.PushSubscriptionRepository;

class PushControllerTest {
	private static final JwtPrincipal USER = new JwtPrincipal(42L, "token", Instant.parse("2099-01-01T00:00:00Z"));
	private static final String P256DH = "BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6"
		+ "SRpkNtoIAiw4";
	private static final String AUTH = "BTBZMqHH6r4Tts7J_aSIgg";

	private static final String FCM = "fcm.googleapis.com";
	private static final PushSettings SETTINGS = new PushSettings("pub", "priv", "mailto:a@b.c", List.of(FCM), null);

	private final PushSubscriptionRepository subscriptions = mock(PushSubscriptionRepository.class);

	@Test
	@DisplayName("올바른 구독은 로그인 사용자로 저장한다")
	void savesSubscription() {
		var controller = new PushController(SETTINGS, subscriptions);

		controller.subscribe(USER, request("https://fcm.googleapis.com/fcm/send/abc", P256DH, AUTH));

		verify(subscriptions).upsert(42L, "https://fcm.googleapis.com/fcm/send/abc", P256DH, AUTH);
	}

	@Test
	@DisplayName("허용한 푸시 서비스의 https 주소가 아니거나 키 길이가 틀린 구독은 400으로 거절한다")
	void rejectsInvalidSubscription() {
		var controller = new PushController(SETTINGS, subscriptions);

		assertThatThrownBy(
			() -> controller.subscribe(USER, request("http://fcm.googleapis.com/fcm/send/abc", P256DH, AUTH)))
			.isInstanceOf(ApiException.class);
		assertThatThrownBy(() -> controller.subscribe(USER, request("https://10.0.0.1/internal", P256DH, AUTH)))
			.isInstanceOf(ApiException.class);
		assertThatThrownBy(() -> controller.subscribe(USER, request("https://evil.example/push", P256DH, AUTH)))
			.isInstanceOf(ApiException.class);
		assertThatThrownBy(
			() -> controller.subscribe(USER, request("https://fcm.googleapis.com/fcm/send/abc", AUTH, AUTH)))
			.isInstanceOf(ApiException.class);
		assertThatThrownBy(
			() -> controller.subscribe(USER, request("https://fcm.googleapis.com/fcm/send/abc", P256DH, "!!")))
			.isInstanceOf(ApiException.class);
		verify(subscriptions, never()).upsert(anyLong(), anyString(), anyString(), anyString());
	}

	@Test
	@DisplayName("VAPID 키가 설정되지 않았으면 공개키 요청은 503이다")
	void vapidKeyUnavailableWithoutSettings() {
		var configured = new PushController(SETTINGS, subscriptions);
		var missing = new PushController(new PushSettings("", "", "mailto:a@b.c", List.of(FCM), null), subscriptions);

		assertThat(configured.vapidPublicKey().publicKey()).isEqualTo("pub");
		assertThatThrownBy(missing::vapidPublicKey).isInstanceOfSatisfying(ApiException.class,
			e -> assertThat(e.status().value()).isEqualTo(503));
	}

	private static PushSubscriptionRequest request(String endpoint, String p256dh, String auth) {
		return new PushSubscriptionRequest(endpoint, new PushSubscriptionRequest.Keys(p256dh, auth));
	}
}
