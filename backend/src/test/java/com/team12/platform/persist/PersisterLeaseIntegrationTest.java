package com.team12.platform.persist;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * 묶음 저장 테스트와 같은 설정을 써서 테스트 컨텍스트(DB 커넥션 풀)를 함께 쓴다.
 * 같은 Worker가 방을 다시 획득해도 이전 획득의 늦은 연장·반납이 새 임대를 건드리지 않는지 실제 Redis로 확인한다.
 */
@ActiveProfiles("persister")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
	"spring.flyway.enabled=true", "spring.data.redis.database=12", "qkok.persister.enabled=false",
	"qkok.persister.batch-size=3", "spring.datasource.hikari.maximum-pool-size=4"
})
class PersisterLeaseIntegrationTest {
	private static final long ROOM = 9_000_000_001L;
	private static final Duration TTL = Duration.ofSeconds(3);

	@Autowired
	private PersisterLease lease;

	@Autowired
	private StringRedisTemplate redis;

	@AfterEach
	void cleanUp() {
		redis.delete(PersisterLease.key(ROOM));
	}

	@Test
	void lateReleaseOfAnExpiredAcquisitionKeepsTheNewLeaseOfTheSameWorker() {
		String first = lease.tryAcquire(ROOM, "persister-a", TTL).orElseThrow();
		// 첫 획득의 임대가 만료된 사이 같은 Worker가 다시 획득한다.
		redis.delete(PersisterLease.key(ROOM));
		String second = lease.tryAcquire(ROOM, "persister-a", TTL).orElseThrow();

		lease.release(ROOM, first);

		assertThat(first).isNotEqualTo(second).startsWith("persister-a:");
		assertThat(redis.opsForValue().get(PersisterLease.key(ROOM))).isEqualTo(second);
		assertThat(lease.renew(ROOM, first, TTL)).isFalse();
		assertThat(lease.renew(ROOM, second, TTL)).isTrue();
	}

	@Test
	void secondAcquisitionFailsWhileTheLeaseIsHeld() {
		String held = lease.tryAcquire(ROOM, "persister-a", TTL).orElseThrow();

		assertThat(lease.tryAcquire(ROOM, "persister-b", TTL)).isEmpty();
		lease.release(ROOM, held);
		assertThat(lease.tryAcquire(ROOM, "persister-b", TTL)).isPresent();
	}
}
