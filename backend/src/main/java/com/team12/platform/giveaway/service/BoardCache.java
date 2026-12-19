package com.team12.platform.giveaway.service;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongFunction;
import java.util.function.LongSupplier;

/**
 * 방별 현황판 응답을 짧게 보관한다(RES-02, SPEC 9.10). 동시에 들어온 요청은 진행 중인 DB 조회 한 번을 함께 기다리므로,
 * 발표 직후 요청이 몰려도 DB 현황판 조회는 방마다 보관 시간당 한 번이다.
 *
 * <p>보관 시간은 조회가 끝난 시각부터 센다. 조회가 보관 시간보다 오래 걸려도 끝나기 전에는 다음 요청이 새 조회를 시작하지 않고
 * 같은 조회를 기다린다. DB가 느려질 때 같은 방 조회가 겹쳐 쌓이지 않게 하기 위해서다. 조회가 실패하면 보관하지 않는다.
 */
final class BoardCache<T> {
	/** 끝난 행사가 많아져도 메모리가 계속 늘지 않도록, 이 수를 넘으면 보관 시간이 지난 항목을 정리한다. */
	static final int PURGE_THRESHOLD = 1_000;

	private final Duration ttl;
	private final LongSupplier nanoTime;
	private final Map<Long, Entry<T>> entries = new ConcurrentHashMap<>();

	BoardCache(Duration ttl, LongSupplier nanoTime) {
		this.ttl = ttl;
		this.nanoTime = nanoTime;
	}

	T get(long roomId, LongFunction<T> loader) {
		long now = nanoTime.getAsLong();
		var created = new Entry<T>();
		var entry = entries.compute(roomId,
			(id, current) -> current != null && !current.isStale(now, ttl) ? current : created);
		if (entry == created) {
			try {
				T value = loader.apply(roomId);
				entry.markLoaded(nanoTime.getAsLong());
				entry.value.complete(value);
			} catch (RuntimeException ex) {
				entries.remove(roomId, entry);
				entry.value.completeExceptionally(ex);
			}
			purgeIfLarge(now);
		}
		try {
			return entry.value.join();
		} catch (CompletionException ex) {
			throw ex.getCause() instanceof RuntimeException runtime ? runtime : ex;
		}
	}

	int size() {
		return entries.size();
	}

	private void purgeIfLarge(long now) {
		if (entries.size() > PURGE_THRESHOLD) {
			entries.values().removeIf(entry -> entry.isStale(now, ttl));
		}
	}

	private static final class Entry<T> {
		private final CompletableFuture<T> value = new CompletableFuture<>();
		private volatile long loadedAt;
		private volatile boolean loaded;

		private void markLoaded(long at) {
			loadedAt = at;
			loaded = true;
		}

		/** 조회 중인 항목은 오래되지 않은 것으로 본다. */
		private boolean isStale(long now, Duration ttl) {
			return loaded && now - loadedAt >= ttl.toNanos();
		}
	}
}
