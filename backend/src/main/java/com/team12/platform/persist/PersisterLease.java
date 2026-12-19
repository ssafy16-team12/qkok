package com.team12.platform.persist;

import java.time.Duration;
import java.util.List;

import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * 방마다 Persister 하나만 저장하도록 하는 Redis 임대({@code room:{r}:lease:persister}, SPEC 7장).
 * 임대는 처리 권한을 나누는 용도이고, 최종 중복 방지는 DB 커서 펜싱이 맡는다.
 */
@Component
@Profile("persister")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class PersisterLease {
	private static final RedisScript<Long> RENEW = RedisScript.of("""
		if redis.call('GET', KEYS[1]) == ARGV[1] then
			return redis.call('PEXPIRE', KEYS[1], ARGV[2])
		end
		return 0
		""", Long.class);
	private static final RedisScript<Long> RELEASE = RedisScript.of("""
		if redis.call('GET', KEYS[1]) == ARGV[1] then
			return redis.call('DEL', KEYS[1])
		end
		return 0
		""", Long.class);

	private final StringRedisTemplate redis;

	static String key(long roomId) {
		return "room:{%d}:lease:persister".formatted(roomId);
	}

	public boolean tryAcquire(long roomId, String owner, Duration ttl) {
		return Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key(roomId), owner, ttl));
	}

	/**
	 * @return 아직 이 Worker의 임대이면 true. false면 다른 Worker가 맡았거나 만료되었다.
	 */
	public boolean renew(long roomId, String owner, Duration ttl) {
		Long renewed = redis.execute(RENEW, List.of(key(roomId)), owner, Long.toString(ttl.toMillis()));
		return renewed != null && renewed == 1;
	}

	public void release(long roomId, String owner) {
		redis.execute(RELEASE, List.of(key(roomId)), owner);
	}
}
