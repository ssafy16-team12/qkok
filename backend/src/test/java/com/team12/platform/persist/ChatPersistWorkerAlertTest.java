package com.team12.platform.persist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.data.redis.RedisConnectionFailureException;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/**
 * Redis가 오래 끊겨 방을 다시 맡지 못해도 연속 실패 경보가 나는지 확인한다(CHAT-11, #119 리뷰).
 */
class ChatPersistWorkerAlertTest {
	private static final Duration ALERT_AFTER = Duration.ofMillis(50);

	private final MeterRegistry meters = new SimpleMeterRegistry();
	private final ChatStreamReader stream = mock(ChatStreamReader.class);
	private final RoomCursorRepository cursors = mock(RoomCursorRepository.class);
	private ChatPersistWorker worker;

	@BeforeEach
	@SuppressWarnings("unchecked")
	void setUp() {
		ObjectProvider<MeterRegistry> registry = mock(ObjectProvider.class);
		when(registry.getIfAvailable(any())).thenReturn(meters);
		var settings = new PersisterSettings(1000, Duration.ofMillis(200), Duration.ofSeconds(3),
			Duration.ofSeconds(10),
			Duration.ofMillis(10), Duration.ofMillis(50), ALERT_AFTER, Duration.ofSeconds(5), Duration.ofSeconds(20));
		worker = new ChatPersistWorker(mock(ChatBatchPersister.class), stream, cursors,
			mock(PersisterLease.class), settings, registry);
		worker.start();
	}

	@AfterEach
	void tearDown() {
		worker.stop();
	}

	@Test
	void alertsAboutAFailingRoomEvenWhenRedisPreventsTakingItAgain() throws InterruptedException {
		// 묶음 저장이 실패한 뒤 Redis 장애로 임대를 잃었다. 방 조회도 실패해 새 실패가 기록되지 않는다.
		worker.recordRetryableFailure(7, new CannotAcquireLockException("redis down"));
		when(stream.findLatestIds()).thenThrow(new RedisConnectionFailureException("redis down"));
		assertThat(alerts()).isZero();
		Thread.sleep(ALERT_AFTER.toMillis() + 20);

		worker.claimRooms();

		assertThat(alerts()).as("방 연속 실패 경보").isOne();
		Thread.sleep(ALERT_AFTER.toMillis() + 20);

		worker.claimRooms();

		// 경보 기준 시간마다 방 경보가 다시 나고, 방 조회 자체의 연속 실패도 경보한다.
		assertThat(alerts()).isEqualTo(3);
		assertThat(worker.failingSince(7)).isNotNull();
	}

	@Test
	void clearsTheFailureWhenAnotherPersisterCaughtUpTheRoom() throws InterruptedException {
		worker.recordRetryableFailure(7, new CannotAcquireLockException("lock timeout"));
		worker.recordRetryableFailure(8, new CannotAcquireLockException("lock timeout"));
		// 방 7은 다른 Persister가 Stream 끝까지 저장했고, 방 8은 아직 밀린 채팅이 있다(임대는 다른 Worker가 잡고 있음).
		when(stream.findLatestIds()).thenAnswer(call -> new HashMap<>(Map.of(7L, "5-0", 8L, "9-0")));
		when(cursors.findLast(anyCollection())).thenReturn(Map.of(7L, "5-0", 8L, "3-0"));
		Thread.sleep(ALERT_AFTER.toMillis() + 20);

		worker.claimRooms();

		assertThat(worker.failingSince(7)).isNull();
		assertThat(worker.failingSince(8)).isNotNull();
		assertThat(alerts()).as("밀린 채팅이 남은 방만 경보").isOne();
	}

	@Test
	void doesNotAlertBeforeTheThresholdAndClearsTheScanStreakOnSuccess() throws InterruptedException {
		when(stream.findLatestIds()).thenThrow(new RedisConnectionFailureException("redis down"))
			.thenReturn(new HashMap<>()).thenThrow(new RedisConnectionFailureException("redis down"));

		worker.claimRooms();
		Thread.sleep(ALERT_AFTER.toMillis() + 20);
		worker.claimRooms();
		worker.claimRooms();

		// 성공 사이에 끼면 연속 실패가 아니므로 경보하지 않는다.
		assertThat(alerts()).isZero();
	}

	private double alerts() {
		return meters.get(ChatPersistWorker.RETRY_ALERTS).counter().count();
	}
}
