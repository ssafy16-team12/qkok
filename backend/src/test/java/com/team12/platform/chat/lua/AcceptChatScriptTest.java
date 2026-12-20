package com.team12.platform.chat.lua;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.LongStream;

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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.team12.platform.chat.ws.TestJwt;

@ActiveProfiles("chat")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class AcceptChatScriptTest {

	private static final long ROOM_ID = 9_000_000_001L;
	private static final TestJwt JWT = TestJwt.create();
	private static final long USER_ID = 42L;
	private static final int RATE_MAX = 5;
	private static final int RATE_WINDOW_SECONDS = 5;
	private static final int DEDUP_SECONDS = 600;
	private static final String NICKNAME = "철수";
	private static final String TEXT = "안녕하세요";

	@Autowired
	private StringRedisTemplate redis;

	@Autowired
	private ChatAcceptanceService acceptance;

	@Autowired
	@SuppressWarnings("rawtypes")
	private RedisScript<List> acceptChatScript;

	@DynamicPropertySource
	static void chatSettings(DynamicPropertyRegistry registry) {
		JWT.properties().forEach((name, value) -> registry.add(name, () -> value));
		registry.add("qkok.chat.allowed-origins", () -> "https://qkok.example");
	}

	@BeforeEach
	void deleteRoomKeys() {
		redis.delete(List.of(ChatKeys.seq(ROOM_ID), ChatKeys.chat(ROOM_ID), ChatKeys.ended(ROOM_ID),
			ChatKeys.paused(ROOM_ID)));
		redis.delete(redis.keys("room:{" + ROOM_ID + "}:ratelimit:*"));
		redis.delete(redis.keys("room:{" + ROOM_ID + "}:dedup:*"));
	}

	@Test
	@DisplayName("남은 시간은 밀리초를 올림한 초로 안내해 안내한 시각보다 일찍 끝나지 않는다")
	void roundsRetryAfterUp() {
		for (int i = 0; i <= RATE_MAX; i++) {
			accept(ROOM_ID, USER_ID, "msg-" + i);
		}
		redis.expire(ChatKeys.rateLimit(ROOM_ID, USER_ID), Duration.ofMillis(2_211));

		assertThat(accept(ROOM_ID, USER_ID, "msg-late").get(1)).isEqualTo("3");
	}

	@Test
	@DisplayName("복구 중지 중에는 실제 접수 경로에서 재전송에 처음 결과를, 새 채팅에 일시 장애를 주고 순번, Stream, 도배 횟수는 그대로다")
	void pausedRoomAnswersResendAndRejectsNewChat() {
		String first = UUID.randomUUID().toString();
		var accepted = acceptance.accept(ROOM_ID, USER_ID, NICKNAME, TEXT, first);
		String counter = redis.opsForValue().get(ChatKeys.rateLimit(ROOM_ID, USER_ID));
		redis.opsForValue().set(ChatKeys.paused(ROOM_ID), "1");

		assertThat(acceptance.accept(ROOM_ID, USER_ID, NICKNAME, TEXT, first)).isEqualTo(accepted);
		assertThat(acceptance.accept(ROOM_ID, USER_ID, NICKNAME, TEXT, UUID.randomUUID().toString()))
			.isEqualTo(new ChatAcceptResult.Rejected(ChatRejectReason.TEMPORARILY_UNAVAILABLE));
		assertThat(redis.opsForValue().get(ChatKeys.seq(ROOM_ID))).isEqualTo("1");
		assertThat(redis.opsForStream().size(ChatKeys.chat(ROOM_ID))).isEqualTo(1);
		assertThat(redis.opsForValue().get(ChatKeys.rateLimit(ROOM_ID, USER_ID))).isEqualTo(counter);
	}

	@Test
	@DisplayName("같은 clientMsgId 재전송은 DUP과 처음 순번, 시각을 돌려주고 Stream에 다시 넣지 않는다")
	void returnsFirstResultForResend() {
		List<Object> first = accept(ROOM_ID, USER_ID, "msg-1");

		List<Object> resend = accept(ROOM_ID, USER_ID, "msg-1");

		assertThat(resend).containsExactly("DUP", first.get(1), first.get(2));
		assertThat(redis.opsForStream().size(ChatKeys.chat(ROOM_ID))).isEqualTo(1);
		assertThat(redis.getExpire(ChatKeys.dedup(ROOM_ID, USER_ID, "msg-1"))).isBetween(1L, (long)DEDUP_SECONDS);
	}

	@Test
	@DisplayName("종료 뒤에도 재전송에는 처음 결과를 돌려주고 새 채팅은 거절한다")
	void answersResendAfterEnd() {
		List<Object> first = accept(ROOM_ID, USER_ID, "msg-1");
		redis.opsForValue().set(ChatKeys.ended(ROOM_ID), "1");

		assertThat(accept(ROOM_ID, USER_ID, "msg-1")).containsExactly("DUP", first.get(1), first.get(2));
		assertThat(accept(ROOM_ID, USER_ID, "msg-2")).containsExactly("ENDED", "", "");
	}

	@Test
	@DisplayName("ended 표시가 없어도 DB가 종료라고 알려 주면 새 채팅을 거절한다")
	void rejectsNewChatWhenDatabaseSaysEnded() {
		assertThat(accept(ROOM_ID, USER_ID, "msg-1", true)).containsExactly("ENDED", "", "");
		assertThat(redis.hasKey(ChatKeys.seq(ROOM_ID))).isFalse();
	}

	@Test
	@DisplayName("재전송은 도배 제한 횟수에 들어가지 않는다")
	void resendDoesNotCountTowardRateLimit() {
		accept(ROOM_ID, USER_ID, "msg-1");
		String counter = redis.opsForValue().get(ChatKeys.rateLimit(ROOM_ID, USER_ID));

		for (int i = 0; i < RATE_MAX; i++) {
			assertThat(accept(ROOM_ID, USER_ID, "msg-1").get(0)).isEqualTo("DUP");
		}

		assertThat(redis.opsForValue().get(ChatKeys.rateLimit(ROOM_ID, USER_ID))).isEqualTo(counter);
		for (int i = 2; i <= RATE_MAX; i++) {
			assertThat(accept(ROOM_ID, USER_ID, "msg-" + i).get(0)).isEqualTo("OK");
		}
	}

	@Test
	@DisplayName("같은 사용자가 창 안에서 한도를 넘으면 남은 초와 함께 RATE_LIMITED이고 순번은 늘지 않는다")
	void rateLimitsSenderWithinWindow() {
		for (int i = 1; i <= RATE_MAX; i++) {
			assertThat(accept(ROOM_ID, USER_ID, "msg-" + i).get(0)).isEqualTo("OK");
		}

		List<Object> limited = accept(ROOM_ID, USER_ID, "msg-over");

		assertThat(limited.get(0)).isEqualTo("RATE_LIMITED");
		assertThat(Integer.parseInt((String)limited.get(1))).isBetween(1, RATE_WINDOW_SECONDS);
		assertThat(limited.get(2)).isEqualTo("");
		assertThat(redis.opsForValue().get(ChatKeys.seq(ROOM_ID))).isEqualTo(String.valueOf(RATE_MAX));
		assertThat(redis.opsForStream().size(ChatKeys.chat(ROOM_ID))).isEqualTo(RATE_MAX);
		assertThat(accept(ROOM_ID, USER_ID + 1, "other-user").get(0)).isEqualTo("OK");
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

		assertThat(result).containsExactly("ENDED", "", "");
		assertThat(redis.hasKey(ChatKeys.seq(ROOM_ID))).isFalse();
		assertThat(redis.hasKey(ChatKeys.chat(ROOM_ID))).isFalse();
	}

	@Test
	@DisplayName("여러 사용자가 동시에 보내도 순번이 빠지거나 겹치지 않고 Stream에 순번 순서로 쌓인다")
	void assignsGaplessSeqUnderConcurrentChats() throws Exception {
		int senders = 50;
		List<Long> expected = LongStream.rangeClosed(1, senders).boxed().toList();
		ExecutorService pool = Executors.newFixedThreadPool(senders);
		CountDownLatch start = new CountDownLatch(1);
		try {
			List<Future<List<Object>>> results = new ArrayList<>();
			for (int i = 0; i < senders; i++) {
				long userId = 1_000L + i;
				results.add(pool.submit(() -> {
					start.await();
					return accept(ROOM_ID, userId, "msg-" + userId);
				}));
			}
			start.countDown();

			List<Long> seqs = new ArrayList<>();
			for (Future<List<Object>> result : results) {
				seqs.add(Long.parseLong((String)result.get(10, TimeUnit.SECONDS).get(1)));
			}
			var records = redis.opsForStream().range(ChatKeys.chat(ROOM_ID), Range.unbounded());

			assertThat(seqs).containsExactlyInAnyOrderElementsOf(expected);
			assertThat(records)
				.extracting(entry -> Long.parseLong((String)entry.getValue().get("seq")))
				.containsExactlyElementsOf(expected);
		} finally {
			pool.shutdownNow();
		}
	}

	@SuppressWarnings("unchecked")
	private List<Object> accept(long roomId, long userId, String clientMsgId) {
		return accept(roomId, userId, clientMsgId, false);
	}

	@SuppressWarnings("unchecked")
	private List<Object> accept(long roomId, long userId, String clientMsgId, boolean knownEnded) {
		List<String> keys = List.of(ChatKeys.seq(roomId), ChatKeys.chat(roomId), ChatKeys.ended(roomId),
			ChatKeys.rateLimit(roomId, userId), ChatKeys.dedup(roomId, userId, clientMsgId), ChatKeys.paused(roomId));
		return redis.execute(acceptChatScript, keys, String.valueOf(userId), NICKNAME, TEXT, clientMsgId,
			String.valueOf(RATE_MAX), String.valueOf(RATE_WINDOW_SECONDS * 1000),
			String.valueOf(DEDUP_SECONDS * 1000),
			knownEnded ? "1" : "0");
	}
}
