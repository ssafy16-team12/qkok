package com.team12.platform.chat.ws;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import com.team12.platform.room.service.RoomQueryService;
import com.team12.platform.room.service.RoomStatus;

/**
 * 방 상태는 SCHEDULED → LIVE → ENDED로만 바뀐다. ENDED는 한 번 보면 계속 기억하고, LIVE는 1분 동안만 믿는다.
 * LIVE를 계속 믿으면 종료 뒤 Redis ended 표시가 만료된 방에 채팅이 다시 접수될 수 있다.
 * SCHEDULED는 곧 바뀔 수 있어 기억하지 않고 매번 DB를 본다. 조회 실패는 그대로 던진다.
 */
@Component
@Profile("chat")
class RoomStatusCache {
	static final Duration LIVE_RECHECK = Duration.ofMinutes(1);

	private final RoomQueryService rooms;
	private final LongSupplier nanoTime;
	private final Map<Long, Remembered> known = new ConcurrentHashMap<>();
	private final Map<Long, CompletableFuture<Optional<RoomStatus>>> loading = new ConcurrentHashMap<>();

	@Autowired
	RoomStatusCache(RoomQueryService rooms) {
		this(rooms, System::nanoTime);
	}

	RoomStatusCache(RoomQueryService rooms, LongSupplier nanoTime) {
		this.rooms = rooms;
		this.nanoTime = nanoTime;
	}

	Optional<RoomStatus> status(long roomId) {
		long now = nanoTime.getAsLong();
		Remembered remembered = known.get(roomId);
		if (remembered != null && remembered.stillValid(now)) {
			return Optional.of(remembered.status());
		}
		return loadOnce(roomId, now);
	}

	/**
	 * 같은 방을 동시에 조회하는 요청은 먼저 시작한 DB 조회 하나의 결과를 함께 쓴다.
	 */
	private Optional<RoomStatus> loadOnce(long roomId, long now) {
		var mine = new CompletableFuture<Optional<RoomStatus>>();
		var running = loading.putIfAbsent(roomId, mine);
		if (running != null) {
			try {
				return running.join();
			} catch (CompletionException e) {
				throw e.getCause() instanceof RuntimeException cause ? cause : e;
			}
		}
		try {
			Optional<RoomStatus> result = load(roomId, now);
			mine.complete(result);
			return result;
		} catch (RuntimeException e) {
			mine.completeExceptionally(e);
			throw e;
		} finally {
			loading.remove(roomId, mine);
		}
	}

	private Optional<RoomStatus> load(long roomId, long now) {
		Optional<RoomStatus> found = rooms.findStatus(roomId);
		if (found.isEmpty() || found.get() == RoomStatus.SCHEDULED) {
			return found;
		}
		// 늦게 끝난 LIVE 조회가 먼저 기억된 ENDED를 덮지 않도록 더 뒤 단계를 남긴다
		return Optional.of(known.merge(roomId, new Remembered(found.get(), now), RoomStatusCache::later).status());
	}

	private static Remembered later(Remembered current, Remembered incoming) {
		return current.status().compareTo(incoming.status()) > 0 ? current : incoming;
	}

	private record Remembered(RoomStatus status, long checkedAt) {
		boolean stillValid(long now) {
			return status == RoomStatus.ENDED || now - checkedAt < LIVE_RECHECK.toNanos();
		}
	}
}
