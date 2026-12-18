package com.team12.platform.chat.ws;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

public class ChatWebSocketSettingsTest {

	@Test
	@DisplayName("허용 출처를 정확히 지정하면 그대로 쓴다")
	void keepsExactOrigins() {
		var settings = new ChatWebSocketSettings(List.of("https://qkok.example"));

		assertThat(settings.allowedOrigins()).containsExactly("https://qkok.example");
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("invalidOrigins")
	@DisplayName("허용 출처가 없거나 비었거나 와일드카드면 시작하지 않는다")
	void rejectsMissingOrWildcardOrigins(String description, List<String> origins) {
		assertThatThrownBy(() -> new ChatWebSocketSettings(origins))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("qkok.chat.allowed-origins");
	}

	static Stream<Arguments> invalidOrigins() {
		return Stream.of(
			Arguments.of("설정 없음", null),
			Arguments.of("빈 목록", List.of()),
			Arguments.of("와일드카드", List.of("https://qkok.example", "*")),
			Arguments.of("빈 문자열", List.of("")),
			Arguments.of("공백만", List.of("https://qkok.example", " ")));
	}
}
