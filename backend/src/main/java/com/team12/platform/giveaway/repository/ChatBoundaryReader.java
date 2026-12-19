package com.team12.platform.giveaway.repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.core.RedisCallback;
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

	private final StringRedisTemplate redis;

	/**
	 * 선착순 시작 경계(PRIZE-02). 채팅 접수 시각({@code received_at})과 같은 Redis 시계로 읽는다.
	 */
	public OffsetDateTime now() {
		Long micros = redis.execute((RedisCallback<Long>)(RedisConnection connection) -> connection.serverCommands()
			.time(TimeUnit.MICROSECONDS));
		if (micros == null) {
			throw new IllegalStateException("Redis 시각을 읽지 못했습니다.");
		}
		return Instant.EPOCH.plus(micros, java.time.temporal.ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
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
}
