package com.team12.platform.giveaway.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

class BoardCacheTest {
	private final AtomicLong clock = new AtomicLong();
	private final BoardCache<String> cache = new BoardCache<>(Duration.ofSeconds(1), clock::get);

	@Test
	void concurrentRequestsShareOneLoad() throws Exception {
		var loads = new AtomicInteger();
		var release = new CountDownLatch(1);
		List<Future<String>> results = new ArrayList<>();
		try (var executor = Executors.newFixedThreadPool(32)) {
			for (int i = 0; i < 32; i++) {
				results.add(executor.submit(() -> cache.get(7, roomId -> {
					loads.incrementAndGet();
					await(release);
					return "board-" + roomId;
				})));
			}
			Thread.sleep(200);
			release.countDown();
			for (var result : results) {
				assertThat(result.get(5, TimeUnit.SECONDS)).isEqualTo("board-7");
			}
		}
		assertThat(loads.get()).isOne();
	}

	@Test
	void reloadsAfterTheTimeToLive() {
		var loads = new AtomicInteger();

		cache.get(7, roomId -> "v" + loads.incrementAndGet());
		clock.addAndGet(Duration.ofMillis(999).toNanos());
		assertThat(cache.get(7, roomId -> "v" + loads.incrementAndGet())).isEqualTo("v1");
		clock.addAndGet(Duration.ofMillis(1).toNanos());
		assertThat(cache.get(7, roomId -> "v" + loads.incrementAndGet())).isEqualTo("v2");
	}

	@Test
	void sharesALoadThatOutlivesTheTimeToLiveAndCountsTheTtlFromCompletion() throws Exception {
		var loads = new AtomicInteger();
		var release = new CountDownLatch(1);
		var entered = new CountDownLatch(1);
		try (var executor = Executors.newFixedThreadPool(2)) {
			Future<String> first = executor.submit(() -> cache.get(7, roomId -> {
				loads.incrementAndGet();
				entered.countDown();
				await(release);
				return "slow";
			}));
			assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
			// 조회가 보관 시간보다 오래 걸린다.
			clock.addAndGet(Duration.ofSeconds(1).toNanos());
			Future<String> second = executor.submit(() -> cache.get(7, roomId -> "v" + loads.incrementAndGet()));
			Thread.sleep(100);
			assertThat(second.isDone()).isFalse();

			release.countDown();
			assertThat(first.get(5, TimeUnit.SECONDS)).isEqualTo("slow");
			assertThat(second.get(5, TimeUnit.SECONDS)).isEqualTo("slow");
		}
		assertThat(loads.get()).isOne();

		// 보관 시간은 조회가 끝난 시각(1초)부터 센다.
		clock.addAndGet(Duration.ofMillis(999).toNanos());
		assertThat(cache.get(7, roomId -> "v" + loads.incrementAndGet())).isEqualTo("slow");
		clock.addAndGet(Duration.ofMillis(1).toNanos());
		assertThat(cache.get(7, roomId -> "v" + loads.incrementAndGet())).isEqualTo("v2");
	}

	@Test
	void doesNotPurgeALoadInProgress() throws Exception {
		var release = new CountDownLatch(1);
		var entered = new CountDownLatch(1);
		try (var executor = Executors.newFixedThreadPool(1)) {
			Future<String> slow = executor.submit(() -> cache.get(-7, roomId -> {
				entered.countDown();
				await(release);
				return "slow";
			}));
			assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
			clock.addAndGet(Duration.ofSeconds(2).toNanos());
			for (long roomId = 0; roomId <= BoardCache.PURGE_THRESHOLD; roomId++) {
				cache.get(roomId, id -> "old");
			}
			clock.addAndGet(Duration.ofSeconds(2).toNanos());
			cache.get(-1, id -> "new");

			assertThat(cache.size()).isEqualTo(2);
			release.countDown();
			assertThat(slow.get(5, TimeUnit.SECONDS)).isEqualTo("slow");
		}
	}

	@Test
	void keepsRoomsSeparate() {
		assertThat(cache.get(1, roomId -> "room-1")).isEqualTo("room-1");
		assertThat(cache.get(2, roomId -> "room-2")).isEqualTo("room-2");
	}

	@Test
	void doesNotKeepFailures() {
		assertThatThrownBy(() -> cache.get(7, roomId -> {
			throw new IllegalStateException("DB unavailable");
		})).isInstanceOf(IllegalStateException.class);

		assertThat(cache.get(7, roomId -> "recovered")).isEqualTo("recovered");
	}

	@Test
	void purgesStaleEntriesWhenItGrows() {
		for (long roomId = 0; roomId <= BoardCache.PURGE_THRESHOLD; roomId++) {
			cache.get(roomId, id -> "old");
		}
		clock.addAndGet(Duration.ofSeconds(2).toNanos());

		cache.get(-1, id -> "new");

		assertThat(cache.size()).isOne();
	}

	private static void await(CountDownLatch latch) {
		try {
			assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(ex);
		}
	}
}
