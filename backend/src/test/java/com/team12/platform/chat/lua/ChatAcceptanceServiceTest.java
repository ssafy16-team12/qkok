package com.team12.platform.chat.lua;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.DefaultRedisScript;

@ExtendWith(MockitoExtension.class)
class ChatAcceptanceServiceTest {

	private static final long ROOM_ID = 7L;
	private static final long USER_ID = 42L;
	private static final String NICKNAME = "철수";
	private static final String TEXT = "안녕하세요";
	private static final String CLIENT_MSG_ID = "3f2b8c1e-9a4d-4e6f-8b7a-1c2d3e4f5a6b";
	private static final List<String> KEYS = List.of(ChatKeys.seq(ROOM_ID), ChatKeys.chat(ROOM_ID),
		ChatKeys.ended(ROOM_ID), ChatKeys.rateLimit(ROOM_ID, USER_ID), ChatKeys.dedup(ROOM_ID, USER_ID, CLIENT_MSG_ID),
		ChatKeys.paused(ROOM_ID));

	@Mock
	private StringRedisTemplate redis;

	@SuppressWarnings("rawtypes")
	private final DefaultRedisScript<List> script = new DefaultRedisScript<>("return nil", List.class);

	private ChatAcceptanceService service;

	@BeforeEach
	void setUp() {
		service = new ChatAcceptanceService(redis, script, new ChatAcceptSettings(null, null, null));
	}

	@Test
	@DisplayName("코드포인트 501자 본문은 Redis 호출 없이 TOO_LONG")
	void rejectsTooLongText() {
		String emojis = "😀".repeat(501);
		String mixed = "😀".repeat(250) + "가".repeat(251);

		assertThat(service.accept(ROOM_ID, USER_ID, NICKNAME, emojis, CLIENT_MSG_ID))
			.isEqualTo(new ChatAcceptResult.Rejected(ChatRejectReason.TOO_LONG));
		assertThat(service.accept(ROOM_ID, USER_ID, NICKNAME, mixed, CLIENT_MSG_ID))
			.isEqualTo(new ChatAcceptResult.Rejected(ChatRejectReason.TOO_LONG));
		verifyNoInteractions(redis);
	}

	@Test
	@DisplayName("null이나 빈 본문은 Redis 호출 없이 INVALID_REQUEST")
	void rejectsEmptyText() {
		assertThat(service.accept(ROOM_ID, USER_ID, NICKNAME, null, CLIENT_MSG_ID))
			.isEqualTo(new ChatAcceptResult.Rejected(ChatRejectReason.INVALID_REQUEST));
		assertThat(service.accept(ROOM_ID, USER_ID, NICKNAME, "", CLIENT_MSG_ID))
			.isEqualTo(new ChatAcceptResult.Rejected(ChatRejectReason.INVALID_REQUEST));
		verifyNoInteractions(redis);
	}

	@Test
	@DisplayName("NUL 문자가 든 본문은 Redis 호출 없이 INVALID_REQUEST")
	void rejectsTextWithNul() {
		assertThat(service.accept(ROOM_ID, USER_ID, NICKNAME, "\0", CLIENT_MSG_ID))
			.isEqualTo(new ChatAcceptResult.Rejected(ChatRejectReason.INVALID_REQUEST));
		assertThat(service.accept(ROOM_ID, USER_ID, NICKNAME, "안녕\0하세요", CLIENT_MSG_ID))
			.isEqualTo(new ChatAcceptResult.Rejected(ChatRejectReason.INVALID_REQUEST));
		verifyNoInteractions(redis);
	}

	@Test
	@DisplayName("UUID가 아닌 clientMsgId는 Redis 호출 없이 INVALID_REQUEST")
	void rejectsInvalidClientMsgId() {
		assertThat(service.accept(ROOM_ID, USER_ID, NICKNAME, TEXT, "not-a-uuid"))
			.isEqualTo(new ChatAcceptResult.Rejected(ChatRejectReason.INVALID_REQUEST));
		assertThat(service.accept(ROOM_ID, USER_ID, NICKNAME, TEXT, null))
			.isEqualTo(new ChatAcceptResult.Rejected(ChatRejectReason.INVALID_REQUEST));
		assertThat(service.accept(ROOM_ID, USER_ID, NICKNAME, TEXT, "1-1-1-1-1"))
			.isEqualTo(new ChatAcceptResult.Rejected(ChatRejectReason.INVALID_REQUEST));
		assertThat(service.accept(ROOM_ID, USER_ID, NICKNAME, TEXT, " " + CLIENT_MSG_ID + " "))
			.isEqualTo(new ChatAcceptResult.Rejected(ChatRejectReason.INVALID_REQUEST));

		verifyNoInteractions(redis);
	}

	@Test
	@DisplayName("코드포인트 500자와 공백만 있는 본문은 원문 그대로 Lua에 전달된다")
	void passesBoundaryTextUnchanged() {
		givenLuaReturns(List.of("OK", "1", "1765350000123456"));
		String emojis = "😀".repeat(500);
		String mixed = "😀".repeat(250) + "가".repeat(250);
		String blank = " ".repeat(500);

		for (String text : List.of(emojis, mixed, blank)) {
			service.accept(ROOM_ID, USER_ID, NICKNAME, text, CLIENT_MSG_ID);

			verify(redis).execute(script, KEYS, String.valueOf(USER_ID), NICKNAME, text, CLIENT_MSG_ID, "5", "5000",
				"600000",
				"0");
		}

	}

	@Test
	@DisplayName("대문자 UUID는 소문자로 바꿔 Lua에 전달된다")
	void normalizesClientMsgIdToLowerCase() {
		givenLuaReturns(List.of("OK", "1", "1765350000123456"));

		service.accept(ROOM_ID, USER_ID, NICKNAME, TEXT, CLIENT_MSG_ID.toUpperCase());

		verify(redis).execute(script, KEYS, String.valueOf(USER_ID), NICKNAME, TEXT, CLIENT_MSG_ID, "5", "5000",
			"600000",
			"0");
	}

	@Test
	@DisplayName("Lua OK 결과는 계약 순서의 KEYS, ARGV로 실행되고 수락 결과가 된다")
	void acceptsWithContractOrder() {
		givenLuaReturns(List.of("OK", "3", "1765350000123456"));

		ChatAcceptResult result = service.accept(ROOM_ID, USER_ID, NICKNAME, TEXT, CLIENT_MSG_ID);

		assertThat(result).isEqualTo(
			new ChatAcceptResult.Accepted(3, Instant.parse("2025-12-10T07:00:00.123456Z")));
		verify(redis).execute(script, KEYS, String.valueOf(USER_ID), NICKNAME, TEXT, CLIENT_MSG_ID, "5", "5000",
			"600000",
			"0");
	}

	@Test
	@DisplayName("Lua ENDED 결과는 EVENT_NOT_LIVE 거절이 된다")
	void rejectsEndedRoom() {
		givenLuaReturns(List.of("ENDED", "", ""));

		ChatAcceptResult result = service.accept(ROOM_ID, USER_ID, NICKNAME, TEXT, CLIENT_MSG_ID);

		assertThat(result).isEqualTo(new ChatAcceptResult.Rejected(ChatRejectReason.EVENT_NOT_LIVE));
	}

	@Test
	@DisplayName("연결 실패와 타임아웃은 재시도 없이 TEMPORARILY_UNAVAILABLE")
	void mapsTransientFailures() {
		when(redis.execute(eq(script), eq(KEYS), any(Object[].class)))
			.thenThrow(new RedisConnectionFailureException("down"))
			.thenThrow(new QueryTimeoutException("timeout"));
		ChatAcceptResult unavailable = new ChatAcceptResult.Rejected(ChatRejectReason.TEMPORARILY_UNAVAILABLE);

		assertThat(service.accept(ROOM_ID, USER_ID, NICKNAME, TEXT, CLIENT_MSG_ID)).isEqualTo(unavailable);
		assertThat(service.accept(ROOM_ID, USER_ID, NICKNAME, TEXT, CLIENT_MSG_ID)).isEqualTo(unavailable);
		verify(redis, times(2)).execute(script, KEYS, String.valueOf(USER_ID), NICKNAME, TEXT, CLIENT_MSG_ID, "5",
			"5000", "600000", "0");
	}

	@Test
	@DisplayName("Redis 명령 오류와 계약 위반은 그대로 전파된다")
	void propagatesPermanentFailures() {
		when(redis.execute(eq(script), eq(KEYS), any(Object[].class)))
			.thenThrow(new RedisSystemException("WRONGTYPE", null))
			.thenReturn(List.of("WAT", "", ""));

		assertThatThrownBy(() -> service.accept(ROOM_ID, USER_ID, NICKNAME, TEXT, CLIENT_MSG_ID))
			.isInstanceOf(RedisSystemException.class);
		assertThatThrownBy(() -> service.accept(ROOM_ID, USER_ID, NICKNAME, TEXT, CLIENT_MSG_ID))
			.isInstanceOf(IllegalStateException.class);
	}

	private void givenLuaReturns(List<String> result) {
		when(redis.execute(eq(script), eq(KEYS), any(Object[].class))).thenReturn(result);
	}

	@Test
	@DisplayName("처음 접수 결과가 남아 있으면 그대로 돌려주고, 없거나 Redis를 쓸 수 없으면 비어 있다")
	void readsPreviousResult() {
		@SuppressWarnings("unchecked") ValueOperations<String, String> values = mock(ValueOperations.class);
		when(redis.opsForValue()).thenReturn(values);
		String key = ChatKeys.dedup(ROOM_ID, USER_ID, CLIENT_MSG_ID);
		when(values.get(key)).thenReturn("3:1765350000123456", null).thenThrow(new QueryTimeoutException("x"));

		assertThat(service.previousResult(ROOM_ID, USER_ID, CLIENT_MSG_ID.toUpperCase()))
			.contains(ChatAcceptResultParser.parse(List.of("OK", "3", "1765350000123456")));
		assertThat(service.previousResult(ROOM_ID, USER_ID, CLIENT_MSG_ID)).isEmpty();
		assertThat(service.previousResult(ROOM_ID, USER_ID, CLIENT_MSG_ID)).isEmpty();
		assertThat(service.previousResult(ROOM_ID, USER_ID, "not-a-uuid")).isEmpty();
	}

	@Test
	@DisplayName("중복 키 보관 시간은 클라이언트 재전송 기간 60초보다 짧게 설정할 수 없다")
	void rejectsDedupTtlShorterThanResendWindow() {
		assertThatThrownBy(() -> new ChatAcceptSettings(null, null, Duration.ofSeconds(59)))
			.isInstanceOf(IllegalArgumentException.class);
		assertThat(new ChatAcceptSettings(null, null, Duration.ofSeconds(60)).dedupTtl())
			.isEqualTo(Duration.ofSeconds(60));
	}
}
