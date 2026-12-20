package com.team12.platform.chat.lua;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class ChatAcceptResultParserTest {

	@Test
	@DisplayName("OK는 순번과 마이크로초 시각을 가진 수락 결과가 된다")
	void parsesAccepted() {
		List<String> raw = List.of("OK", "3", "1765350000123456");

		ChatAcceptResult result = ChatAcceptResultParser.parse(raw);

		assertThat(result).isEqualTo(
			new ChatAcceptResult.Accepted(3, Instant.parse("2025-12-10T07:00:00.123456Z")));
	}

	@Test
	@DisplayName("ENDED는 EVENT_NOT_LIVE 거절이 된다")
	void parsesEndedAsEventNotLive() {
		List<String> raw = List.of("ENDED", "", "");

		ChatAcceptResult result = ChatAcceptResultParser.parse(raw);

		assertThat(result).isEqualTo(new ChatAcceptResult.Rejected(ChatRejectReason.EVENT_NOT_LIVE));
	}

	@Test
	@DisplayName("PAUSED는 TEMPORARILY_UNAVAILABLE 거절이 된다")
	void parsesPausedAsTemporarilyUnavailable() {
		assertThat(ChatAcceptResultParser.parse(List.of("PAUSED", "", "")))
			.isEqualTo(new ChatAcceptResult.Rejected(ChatRejectReason.TEMPORARILY_UNAVAILABLE));
	}

	@Test
	@DisplayName("DUP은 처음 접수 결과와 같은 접수 성공이 된다")
	void parsesDuplicateAsAccepted() {
		assertThat(ChatAcceptResultParser.parse(List.of("DUP", "7", "1765350000123456")))
			.isEqualTo(ChatAcceptResultParser.parse(List.of("OK", "7", "1765350000123456")));
	}

	@Test
	@DisplayName("RATE_LIMITED는 남은 초와 함께 거절이 되고, 0 이하면 1초로 안내한다")
	void parsesRateLimitedWithRetryAfter() {
		assertThat(ChatAcceptResultParser.parse(List.of("RATE_LIMITED", "3", "")))
			.isEqualTo(new ChatAcceptResult.Rejected(ChatRejectReason.RATE_LIMITED, 3));
		assertThat(ChatAcceptResultParser.parse(List.of("RATE_LIMITED", "-1", "")))
			.isEqualTo(new ChatAcceptResult.Rejected(ChatRejectReason.RATE_LIMITED, 1));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("contractViolations")
	@DisplayName("계약에 맞지 않는 결과는 IllegalStateException")
	void rejectsContractViolation(String description, List<?> raw) {
		assertThatThrownBy(() -> ChatAcceptResultParser.parse(raw))
			.isInstanceOf(IllegalStateException.class);
	}

	static Stream<Arguments> contractViolations() {
		String micros = "1765350000123456";
		return Stream.of(
			// 구조
			Arguments.of("리스트 null", null),
			Arguments.of("null 하나만 든 리스트", Arrays.asList((Object)null)),
			Arguments.of("길이 1", List.of("ENDED")),
			Arguments.of("길이 2", List.of("OK", "3")),
			Arguments.of("길이 4", List.of("OK", "3", micros, "extra")),
			Arguments.of("원소 null", Arrays.asList("OK", null, micros)),
			Arguments.of("Long 원소", List.of("OK", 3L, micros)),
			Arguments.of("모르는 status", List.of("WAT", "", "")),
			Arguments.of("RATE_LIMITED 남은 초가 숫자 아님", List.of("RATE_LIMITED", "x", "")),
			Arguments.of("RATE_LIMITED 셋째 값 있음", List.of("RATE_LIMITED", "3", "x")),
			// OK 값
			Arguments.of("seq 0", List.of("OK", "0", micros)),
			Arguments.of("seq 음수", List.of("OK", "-1", micros)),
			Arguments.of("seq 숫자 아님", List.of("OK", "abc", micros)),
			Arguments.of("seq long 초과", List.of("OK", "9223372036854775808", micros)),
			Arguments.of("acceptedAt 15자리", List.of("OK", "3", "176535000012345")),
			Arguments.of("acceptedAt 17자리", List.of("OK", "3", "17653500001234567")),
			Arguments.of("acceptedAt 숫자 아님", List.of("OK", "3", "17653500001234ab")),
			// ENDED 값
			Arguments.of("ENDED 둘째 칸이 비어 있지 않음", List.of("ENDED", "1", "")),
			Arguments.of("ENDED 셋째 칸이 비어 있지 않음", List.of("ENDED", "", "unexpected")));
	}
}
