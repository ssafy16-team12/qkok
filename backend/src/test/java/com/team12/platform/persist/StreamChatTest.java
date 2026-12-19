package com.team12.platform.persist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class StreamChatTest {
	@Test
	void readsFieldsWrittenByTheAcceptLuaScript() {
		var chat = StreamChat.parse("1700000000000-0", record());

		assertThat(chat.streamId()).isEqualTo("1700000000000-0");
		assertThat(chat.seq()).isEqualTo(7);
		assertThat(chat.userId()).isEqualTo(42);
		assertThat(chat.text()).isEqualTo("안녕하세요");
		assertThat(chat.clientMsgId()).isEqualTo("b6f1c0de-0000-4000-8000-000000000001");
		assertThat(chat.acceptedAt()).isEqualTo(Instant.parse("2026-12-19T01:02:03.000456Z"));
	}

	@Test
	void keepsWhitespaceOnlyTextAsIs() {
		var fields = record();
		fields.put("text", "   ");

		assertThat(StreamChat.parse("1-0", fields).text()).isEqualTo("   ");
	}

	@ParameterizedTest
	@CsvSource({"seq, ''", "seq, 0", "seq, abc", "userId, -1", "text, ''", "clientMsgId, ''", "acceptedAt, x"})
	void rejectsRecordsThatCannotBeStored(String field, String value) {
		var fields = record();
		fields.put(field, value);

		assertThatThrownBy(() -> StreamChat.parse("1-0", fields))
			.isInstanceOf(InvalidChatRecordException.class)
			.hasMessageContaining(field)
			.hasMessageNotContaining("안녕하세요");
	}

	@Test
	void rejectsMissingFields() {
		var fields = record();
		fields.remove("clientMsgId");

		assertThatThrownBy(() -> StreamChat.parse("1-0", fields)).isInstanceOf(InvalidChatRecordException.class);
	}

	private static Map<String, String> record() {
		var fields = new HashMap<String, String>();
		fields.put("seq", "7");
		fields.put("userId", "42");
		fields.put("nickname", "참여자");
		fields.put("text", "안녕하세요");
		fields.put("clientMsgId", "b6f1c0de-0000-4000-8000-000000000001");
		fields.put("acceptedAt", Long.toString(Instant.parse("2026-12-19T01:02:03Z").getEpochSecond()) + "000456");
		return fields;
	}
}
