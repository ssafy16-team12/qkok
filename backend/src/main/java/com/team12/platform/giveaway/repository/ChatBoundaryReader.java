package com.team12.platform.giveaway.repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import com.team12.platform.chat.lua.ChatKeys;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * 채팅 접수와 같은 Redis에서 경품 경계를 읽는다. 채팅 접수 Lua가 Redis {@code TIME}으로 접수 시각을 정하고
 * {@code INCR}과 {@code XADD}를 한 번에 하므로, 같은 시계와 같은 순번·Stream 위치로 경계를 정할 수 있다.
 */
@Component
@Profile("api")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class ChatBoundaryReader {
	/** 현재 순번과 Stream의 마지막 발급 ID를 함께 읽는다(SPEC 16.4). Stream이 없으면 {@code 0-0}. */
	private static final RedisScript<List> CUTOFF = RedisScript.of("""
		local seq = redis.call('GET', KEYS[1]) or '0'
		local lastId = '0-0'
		if redis.call('EXISTS', KEYS[2]) == 1 then
			local info = redis.call('XINFO', 'STREAM', KEYS[2])
			for i = 1, #info, 2 do
				if info[i] == 'last-generated-id' then
					lastId = info[i + 1]
				end
			end
		end
		return {seq, lastId}
		""", List.class);

	/**
	 * 시각과 현재 순번을 한 번에 읽는다. 채팅 접수 Lua와 같은 Redis에서 원자적으로 실행되므로, 이 순번 이하의 채팅은 모두
	 * 이 시점 전에, 이 순번보다 큰 채팅은 모두 이 시점 뒤에 접수되었다.
	 */
	private static final RedisScript<List> START = RedisScript.of("""
		local t = redis.call('TIME')
		local seq = redis.call('GET', KEYS[1]) or '0'
		return {t[1], t[2], seq}
		""", List.class);

	private final StringRedisTemplate redis;

	/**
	 * 선착순 시작 경계(PRIZE-02). 채팅 접수 시각({@code received_at})과 같은 Redis 시계와, 같은 순간의 채팅 순번을 읽는다.
	 * 판정은 순번으로 시작 전후를 나눠 같은 마이크로초에 접수된 채팅도 실제 접수 순서로 구분한다(SPEC 16.3).
	 */
	public StartBoundary readStart(long roomId) {
		List<?> result = redis.execute(START, List.of(ChatKeys.seq(roomId)));
		if (result == null || result.size() != 3) {
			throw new IllegalStateException("선착순 시작 경계를 읽지 못했습니다.");
		}
		long seconds = Long.parseLong(String.valueOf(result.get(0)));
		long micros = Long.parseLong(String.valueOf(result.get(1)));
		var opensAt = Instant.ofEpochSecond(seconds, micros * 1_000).atOffset(ZoneOffset.UTC);
		return new StartBoundary(opensAt, Long.parseLong(String.valueOf(result.get(2))));
	}

	/**
	 * 랜덤 마감 경계(PRIZE-08). 이 순번까지 접수된 채팅이 후보이고, 추첨은 이 Stream 위치까지 저장된 뒤 진행한다.
	 */
	public Cutoff readCutoff(long roomId) {
		List<?> result = redis.execute(CUTOFF, List.of(ChatKeys.seq(roomId), ChatKeys.chat(roomId)));
		if (result == null || result.size() != 2) {
			throw new IllegalStateException("랜덤 마감 경계를 읽지 못했습니다.");
		}
		return new Cutoff(Long.parseLong(String.valueOf(result.get(0))), String.valueOf(result.get(1)));
	}

	public record Cutoff(long seq, String streamId) {
	}

	/**
	 * @param seq 시작 순간의 채팅 순번. 이보다 큰 순번의 채팅만 응모로 판정한다.
	 */
	public record StartBoundary(OffsetDateTime opensAt, long seq) {
	}
}
