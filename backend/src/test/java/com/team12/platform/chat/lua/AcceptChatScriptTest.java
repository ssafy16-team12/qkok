package com.team12.platform.chat.lua;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.test.context.ActiveProfiles;

@ActiveProfiles("chat")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class AcceptChatScriptTest {

	private static final long ROOM_ID = 9_000_000_001L;
	private static final long USER_ID = 42L;
	private static final String NICKNAME = "철수";
	private static final String TEXT = "안녕하세요";

	@Autowired
	private StringRedisTemplate redis;

	@Autowired
	@SuppressWarnings("rawtypes")
	private RedisScript<List> acceptChatScript;

	@BeforeEach
	void deleteRoomKeys() {
		redis.delete(List.of(ChatKeys.seq(ROOM_ID), ChatKeys.chat(ROOM_ID), ChatKeys.ended(ROOM_ID)));
	}

	@Test
	@DisplayName("첫 채팅은 OK와 순번 1을 문자열로 반환한다")
	void acceptsFirstChatWithSeqOne() {
		List<Object> result = accept(ROOM_ID, USER_ID, "msg-1");

		assertThat(result).hasSize(3).hasOnlyElementsOfType(String.class);
		assertThat(result.get(0)).isEqualTo("OK");
		assertThat(result.get(1)).isEqualTo("1");
	}

	@Test
	@DisplayName("두 번째 채팅은 순번 2를 받는다")
	void incrementsSeqForNextChat() {
		accept(ROOM_ID, USER_ID, "msg-1");

		List<Object> result = accept(ROOM_ID, USER_ID, "msg-2");

		assertThat(result).hasSize(3);
		assertThat(result.get(1)).isEqualTo("2");
	}

	@Test
	@DisplayName("접수한 채팅은 보낸 값과 같은 순번과 시각으로 Stream에 기록된다")
	void appendsChatToStreamWithSentValues() {
		List<Object> result = accept(ROOM_ID, USER_ID, "msg-1");

		var records = redis.opsForStream().range(ChatKeys.chat(ROOM_ID), Range.unbounded());

		assertThat(result).hasSize(3);
		assertThat((String)result.get(2)).matches("\\d{16}");
		assertThat(records).hasSize(1);
		assertThat(records.getFirst().getValue())
			.containsOnlyKeys("seq", "userId", "nickname", "text", "clientMsgId", "acceptedAt")
			.containsEntry("seq", result.get(1))
			.containsEntry("userId", String.valueOf(USER_ID))
			.containsEntry("nickname", NICKNAME)
			.containsEntry("text", TEXT)
			.containsEntry("clientMsgId", "msg-1")
			.containsEntry("acceptedAt", result.get(2));
	}

	@Test
	@DisplayName("종료된 방은 ENDED를 반환하고 순번과 Stream을 만들지 않는다")
	void rejectsChatWhenRoomEnded() {
		redis.opsForValue().set(ChatKeys.ended(ROOM_ID), "1");

		List<Object> result = accept(ROOM_ID, USER_ID, "msg-1");

		assertThat(result).hasSize(3);
		assertThat(result.get(0)).isEqualTo("ENDED");
		assertThat(redis.hasKey(ChatKeys.seq(ROOM_ID))).isFalse();
		assertThat(redis.hasKey(ChatKeys.chat(ROOM_ID))).isFalse();
	}

	@SuppressWarnings("unchecked")
	private List<Object> accept(long roomId, long userId, String clientMsgId) {
		List<String> keys = List.of(ChatKeys.seq(roomId), ChatKeys.chat(roomId), ChatKeys.ended(roomId));
		return redis.execute(acceptChatScript, keys, String.valueOf(userId), NICKNAME, TEXT, clientMsgId);
	}
}
