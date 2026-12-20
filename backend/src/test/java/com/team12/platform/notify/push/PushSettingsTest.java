package com.team12.platform.notify.push;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PushSettingsTest {
	private static final PushSettings SETTINGS = new PushSettings("pub", "priv", "mailto:a@b.c",
		List.of("fcm.googleapis.com", ".notify.windows.com"), null);

	@ParameterizedTest
	@ValueSource(strings = {"https://fcm.googleapis.com/fcm/send/abc",
		"https://wns2-sg2p.notify.windows.com/w/?token=x"})
	@DisplayName("허용한 푸시 서비스의 https 주소는 받는다")
	void allowsListedPushServices(String endpoint) {
		assertThat(SETTINGS.allowsEndpoint(endpoint)).isTrue();
	}

	@ParameterizedTest
	@ValueSource(strings = {"http://fcm.googleapis.com/fcm/send/abc", "https://fcm.googleapis.com:8443/x",
		"https://fcm.googleapis.com.evil.example/x", "https://evilnotify.windows.com/x", "https://127.0.0.1/x",
		"https://user@fcm.googleapis.com/x", "not a url"})
	@DisplayName("허용 목록 밖이거나 https 기본 포트가 아닌 주소는 거절한다")
	void rejectsOtherDestinations(String endpoint) {
		assertThat(SETTINGS.allowsEndpoint(endpoint)).isFalse();
	}
}
