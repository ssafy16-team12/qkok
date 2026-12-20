package com.team12.platform.persist;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * 방마다 Persister 하나만 저장하도록 하는 Redis 임대({@code room:{r}:lease:persister}, SPEC 7장).
 * 임대는 처리 권한을 나누는 용도이고, 최종 중복 방지는 DB 커서 펜싱이 맡는다.
 *
 * <p>획득할 때마다 고유 토큰을 값으로 쓴다. 임대가 만료된 사이 같은 Worker가 다시 획득해도, 이전 획득의 늦은 연장·반납이
 * 새 임대를 건드리지 않는다.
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

	public static String key(long roomId) {
		return "room:{%d}:lease:persister".formatted(roomId);
	}

	/**
	 * @param owner 로그에서 Worker를 구분하는 접두사
	 * @return 획득에 성공하면 이번 획득의 토큰. 연장과 반납에 같은 토큰을 써야 한다.
	 */
	public Optional<String> tryAcquire(long roomId, String owner, Duration ttl) {
		String token = owner + ":" + UUID.randomUUID();
		return Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key(roomId), token, ttl))
			? Optional.of(token)
			: Optional.empty();
	}

	/**
	 * @return 아직 이 토큰의 임대이면 true. false면 만료되었거나 다른 획득이 맡았다.
	 */
	public boolean renew(long roomId, String token, Duration ttl) {
		Long renewed = redis.execute(RENEW, List.of(key(roomId)), token, Long.toString(ttl.toMillis()));
		return renewed != null && renewed == 1;
	}

	/**
	 * 이 토큰의 임대일 때만 지운다.
	 */
	public void release(long roomId, String token) {
		redis.execute(RELEASE, List.of(key(roomId)), token);
	}
}
