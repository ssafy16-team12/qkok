package com.team12.platform.notify.push;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

class PushMessagesTest {
	private static final JsonMapper JSON = JsonMapper.builder().build();

	@Test
	@DisplayName("답변 시작 푸시에는 사용자가 쓴 대표 질문을 넣지 않는다")
	void answerStartedOmitsQuestionText() {
		String payload = """
			{"eventId": 3, "eventTitle": "행사", "groupId": 9, "representativeText": "제 번호 010-1234-5678로 연락"}
			""";

		String body = new String(PushMessages.toPushBody(JSON, 11L, "ANSWER_STARTED", payload),
			StandardCharsets.UTF_8);

		assertThat(body).doesNotContain("010-1234-5678").contains("\"url\":\"/events/3\"").contains("\"tag\":\"11\"");
	}
}
