package com.team12.platform.persist;

import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import lombok.extern.slf4j.Slf4j;

/**
 * Persister 실행 진입점. Redis 채팅 Stream 중 DB 커서보다 앞선 방을 찾아 임대를 잡고, 방마다 가상 스레드 하나로
 * {@link ChatBatchPersister}를 반복한다. 새 채팅이 한동안 없거나 임대를 잃으면 방 처리를 끝내고 임대를 반납한다.
 *
 * <p>임대 연장은 전용 스케줄러({@value #LEASE_SCHEDULER})에서 실행한다. 기본 스케줄러를 함께 쓰는 방 탐색·질문 분류가
 * 길어져도 연장이 밀려 임대가 만료되지 않게 하려는 것이다.
 *
 * <p>묶음 저장이 일시 오류로 실패하면 롤백된 같은 위치부터 100ms에서 5초까지 늘려 가며 다시 시도하고, 그 밖의 실패(순번 충돌
 * 등)는 그 방 처리를 멈추고 경보를 낸다(SPEC 16.2, CHAT-11). 경보는 오류 로그와 지표
 * ({@value #HALTED_ROOMS}, {@value #BATCH_TIMER}, {@value #RETRIES}, {@value #RETRY_ALERTS}, {@value #HALTS})로 남긴다.
 * 연속 실패 시간은 방별로 기록해, 연결 오류로 임대를 잃고 다시 맡아도 이어서 센다. 저장에 성공하면 초기화한다. 경보 판정은
 * 방 조회 주기마다 따로 해서, Redis 장애로 방을 다시 맡지 못하는 동안에도 경보가 난다. 방 조회 자체가 계속 실패해도 경보를 낸다.
 * 다른 Persister가 저장을 끝내 밀린 채팅이 없어진 방의 실패 기록은 방 조회 때 지운다.
 * 빈 조회({@value #IDLE_POLL_TIMER})와 펜싱({@value #FENCED})은 묶음 저장 시간과 따로 센다.
 *
 * <p>종료할 때는 새 묶음을 시작하지 않고 진행 중인 묶음을 끝낸 뒤 임대를 반납한다(SPEC 17장 종료 순서). 대기 시간을 넘겨
 * 중단된 묶음은 한 트랜잭션이라 부분 커밋되지 않는다.
 */
@Slf4j
@Component
@EnableScheduling
@Profile("persister")
@ConditionalOnProperty(name = "qkok.persister.enabled", havingValue = "true", matchIfMissing = true)
public class ChatPersistWorker implements SmartLifecycle {
	static final String LEASE_SCHEDULER = "persisterLeaseScheduler";
	static final String HALTED_ROOMS = "qkok.persister.rooms.halted";
	static final String BATCH_TIMER = "qkok.persister.batch";
	static final String RETRIES = "qkok.persister.batch.retries";
	static final String RETRY_ALERTS = "qkok.persister.batch.retry.alerts";
	static final String IDLE_POLL_TIMER = "qkok.persister.poll.idle";
	static final String FENCED = "qkok.persister.batch.fenced";
	static final String HALTS = "qkok.persister.rooms.halts";

	private final ChatBatchPersister persister;
	private final ChatStreamReader stream;
	private final RoomCursorRepository cursors;
	private final PersisterLease lease;
	private final PersisterSettings settings;
	private final String owner = "persister-" + UUID.randomUUID();
	private final Map<Long, RoomTask> active = new ConcurrentHashMap<>();
	private final Set<Long> halted = ConcurrentHashMap.newKeySet();
	private final Map<Long, FailureStreak> failures = new ConcurrentHashMap<>();
	/** 방 조회가 연속으로 실패한 기록. 이 Worker 하나뿐이라 방 ID 대신 하나만 둔다. */
	private final AtomicReference<FailureStreak> scanFailure = new AtomicReference<>();
	private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
	private final Timer batchTimer;
	private final Timer idlePollTimer;
	private final Counter retries;
	private final Counter retryAlerts;
	private final Counter fenced;
	private final Counter halts;
	private volatile boolean running;

	ChatPersistWorker(ChatBatchPersister persister, ChatStreamReader stream, RoomCursorRepository cursors,
		PersisterLease lease, PersisterSettings settings, ObjectProvider<MeterRegistry> meterRegistry) {
		this.persister = persister;
		this.stream = stream;
		this.cursors = cursors;
		this.lease = lease;
		this.settings = settings;
		var meters = meterRegistry.getIfAvailable(SimpleMeterRegistry::new);
		Gauge.builder(HALTED_ROOMS, halted, Set::size)
			.description("오류로 처리를 멈춘 방 수. 1 이상이면 경보")
			.register(meters);
		this.batchTimer = Timer.builder(BATCH_TIMER)
			.description("채팅 묶음 저장 처리 시간")
			.publishPercentiles(0.99)
			.register(meters);
		this.idlePollTimer = Timer.builder(IDLE_POLL_TIMER)
			.description("새 채팅이 없어 저장하지 않은 조회 시간")
			.register(meters);
		this.retries = Counter.builder(RETRIES).description("일시 오류로 롤백하고 다시 시도한 묶음 수").register(meters);
		this.retryAlerts = Counter.builder(RETRY_ALERTS)
			.description("일시 오류가 경보 기준 시간 넘게 이어져 낸 경보 수")
			.register(meters);
		this.fenced = Counter.builder(FENCED).description("다른 Persister가 먼저 저장해 멈춘 묶음 수").register(meters);
		this.halts = Counter.builder(HALTS).description("오류로 처리를 멈춘 횟수").register(meters);
	}

	@Bean(name = LEASE_SCHEDULER, defaultCandidate = false)
	static ThreadPoolTaskScheduler persisterLeaseScheduler() {
		var scheduler = new ThreadPoolTaskScheduler();
		scheduler.setThreadNamePrefix("persister-lease-");
		return scheduler;
	}

	@Scheduled(fixedDelayString = "${qkok.persister.scan-interval:1s}")
	void claimRooms() {
		if (!running) {
			return;
		}
		try {
			var latest = stream.findLatestIds();
			clearRecoveredFailures(latest);
			latest.keySet().removeAll(active.keySet());
			latest.keySet().removeAll(halted);
			var saved = cursors.findLast(latest.keySet());
			latest.forEach((roomId, latestId) -> {
				String cursor = saved.getOrDefault(roomId, RoomCursorRepository.START);
				if (StreamIds.isAfter(latestId, cursor) && running) {
					lease.tryAcquire(roomId, owner, settings.leaseTtl()).ifPresent(token -> start(roomId, token));
				}
			});
			scanFailure.set(null);
		} catch (DataAccessException ex) {
			long now = System.nanoTime();
			var streak = scanFailure.updateAndGet(current -> current == null ? new FailureStreak(now) : current);
			if (shouldAlert(streak, now)) {
				log.error("[경보] Persister가 저장할 방을 조회하지 못하고 있습니다. failingFor={}s error={}",
					Duration.ofNanos(now - streak.since).toSeconds(), ex.getClass().getSimpleName());
			} else {
				log.warn("Persister 대상 방 조회를 다시 시도합니다. error={}", ex.getClass().getSimpleName());
			}
		} finally {
			alertLongFailures();
		}
	}

	/**
	 * 다른 Persister가 남은 채팅을 저장해 밀린 채팅이 없어진 방의 실패 기록을 지운다. 이 Worker가 그 방을 다시 맡지 않으면
	 * 저장 성공으로 지워질 기회가 없어, 회복된 뒤에도 경보가 이어지기 때문이다.
	 */
	private void clearRecoveredFailures(Map<Long, String> latest) {
		var waiting = failures.keySet().stream().filter(roomId -> !active.containsKey(roomId)).toList();
		if (waiting.isEmpty()) {
			return;
		}
		var saved = cursors.findLast(waiting);
		for (long roomId : waiting) {
			String latestId = latest.get(roomId);
			String cursor = saved.getOrDefault(roomId, RoomCursorRepository.START);
			if (latestId == null || !StreamIds.isAfter(latestId, cursor)) {
				failures.remove(roomId);
			}
		}
	}

	/**
	 * 실패 중인 방의 경보를 묶음 실패와 따로 판정한다. 연결 오류로 임대를 잃고 방을 다시 맡지 못하면 새 실패가 기록되지 않으므로,
	 * 조회 주기마다 남아 있는 실패 기록을 확인한다.
	 */
	void alertLongFailures() {
		long now = System.nanoTime();
		failures.forEach((roomId, streak) -> {
			if (!active.containsKey(roomId) && shouldAlert(streak, now)) {
				log.error("[경보] 채팅 묶음 저장 실패가 이어져 방을 다시 맡지 못하고 있습니다. roomId={} failingFor={}s", roomId,
					Duration.ofNanos(now - streak.since).toSeconds());
			}
		});
	}

	/** 실패가 경보 기준 시간을 넘었으면 그 시간마다 한 번 경보한다. 경보하면 지표를 올린다. */
	private boolean shouldAlert(FailureStreak streak, long now) {
		long alertAfter = settings.retryAlertAfter().toNanos();
		synchronized (streak) {
			if (now - streak.since >= alertAfter && (streak.alertedAt == 0 || now - streak.alertedAt >= alertAfter)) {
				streak.alertedAt = now;
				retryAlerts.increment();
				return true;
			}
			return false;
		}
	}

	@Scheduled(fixedDelayString = "${qkok.persister.lease-renew-interval:1s}", scheduler = LEASE_SCHEDULER)
	void renewLeases() {
		active.forEach((roomId, task) -> {
			try {
				if (!lease.renew(roomId, task.token, settings.leaseTtl())) {
					task.leaseLost = true;
				}
			} catch (DataAccessException ex) {
				// 연장하지 못하면 다른 Worker가 맡을 수 있으므로 처리를 멈춘다. 커서 펜싱이 중복 커밋을 막는다.
				task.leaseLost = true;
			}
		});
	}

	private void start(long roomId, String token) {
		var task = new RoomTask(roomId, token);
		active.put(roomId, task);
		try {
			executor.execute(task);
		} catch (RuntimeException ex) {
			active.remove(roomId, task);
			lease.release(roomId, token);
			throw ex;
		}
	}

	@Override
	public void start() {
		running = true;
	}

	@Override
	public void stop() {
		running = false;
		executor.shutdown();
		try {
			if (!executor.awaitTermination(settings.shutdownWait().toMillis(), TimeUnit.MILLISECONDS)) {
				log.warn("Persister 종료 대기 시간을 넘겨 남은 방 처리를 중단합니다. rooms={}", active.keySet());
				executor.shutdownNow();
			}
		} catch (InterruptedException ex) {
			executor.shutdownNow();
			Thread.currentThread().interrupt();
		}
	}

	@Override
	public boolean isRunning() {
		return running;
	}

	Set<Long> activeRooms() {
		return Set.copyOf(active.keySet());
	}

	Set<Long> haltedRooms() {
		return Set.copyOf(halted);
	}

	/** 연속 실패가 시작된 시각(System.nanoTime). 실패 중이 아니면 null. */
	Long failingSince(long roomId) {
		var streak = failures.get(roomId);
		return streak == null ? null : streak.since;
	}

	/**
	 * 일시 오류를 기록하고, 실패가 경보 기준 시간 넘게 이어지면 그 시간마다 한 번 경보를 낸다.
	 */
	void recordRetryableFailure(long roomId, RuntimeException failure) {
		retries.increment();
		long now = System.nanoTime();
		var streak = failures.computeIfAbsent(roomId, id -> new FailureStreak(now));
		if (shouldAlert(streak, now)) {
			log.error("[경보] 채팅 묶음 저장이 계속 실패하고 있습니다. roomId={} failingFor={}s error={}", roomId,
				Duration.ofNanos(now - streak.since).toSeconds(), failure.getClass().getSimpleName());
		} else {
			log.warn("채팅 묶음 저장을 롤백하고 다시 시도합니다. roomId={} error={}", roomId,
				failure.getClass().getSimpleName());
		}
	}

	/** 연속 실패. 경보 시각은 방 작업과 방 조회 주기가 함께 판정하므로 {@link #shouldAlert}에서 잠그고 고친다. */
	private static final class FailureStreak {
		private final long since;
		private volatile long alertedAt;

		private FailureStreak(long since) {
			this.since = since;
		}
	}

	private final class RoomTask implements Runnable {
		private final long roomId;
		private final String token;
		private volatile boolean leaseLost;

		private RoomTask(long roomId, String token) {
			this.roomId = roomId;
			this.token = token;
		}

		@Override
		public void run() {
			try {
				cursors.ensure(roomId);
				processUntilIdle();
			} catch (RuntimeException ex) {
				if (BatchFailures.isRetryable(ex)) {
					// 다음 조회 때 다시 맡는다. 연속 실패 시간은 방별 기록으로 이어진다.
					recordRetryableFailure(roomId, ex);
				} else {
					halt(ex);
				}
			} finally {
				// 이 작업의 항목과 이 획득의 임대만 정리한다.
				active.remove(roomId, this);
				releaseQuietly();
			}
		}

		private void processUntilIdle() {
			var backoff = new RetryBackoff(settings.retryInitialDelay(), settings.retryMaxDelay());
			long idleSince = System.nanoTime();
			while (running && !leaseLost && !Thread.currentThread().isInterrupted()) {
				ChatBatchPersister.BatchResult result;
				long started = System.nanoTime();
				try {
					result = persister.persistNext(roomId);
				} catch (RuntimeException ex) {
					if (!BatchFailures.isRetryable(ex)) {
						halt(ex);
						return;
					}
					// 묶음은 롤백되었으므로 같은 위치부터 다시 시도한다.
					recordRetryableFailure(roomId, ex);
					if (!pause(backoff.next())) {
						return;
					}
					continue;
				}
				Duration elapsed = Duration.ofNanos(System.nanoTime() - started);
				backoff.reset();
				failures.remove(roomId);
				if (result == ChatBatchPersister.BatchResult.FENCED) {
					fenced.increment();
					log.warn("다른 Persister가 먼저 저장해 방 처리를 멈춥니다. roomId={}", roomId);
					return;
				}
				if (result == ChatBatchPersister.BatchResult.PERSISTED) {
					batchTimer.record(elapsed);
					idleSince = System.nanoTime();
					continue;
				}
				idlePollTimer.record(elapsed);
				if (Duration.ofNanos(System.nanoTime() - idleSince).compareTo(settings.idleTimeout()) > 0
					|| !pause(settings.pollInterval())) {
					return;
				}
			}
		}

		/**
		 * 다시 해도 같은 결과일 수 있는 실패(순번 충돌 등)다. 이 Worker는 재시작 전까지 이 방을 다시 맡지 않는다.
		 * 데이터 복구 절차는 OPS-02 런북을 따른다.
		 */
		private void halt(RuntimeException failure) {
			failures.remove(roomId);
			halted.add(roomId);
			halts.increment();
			log.error("[경보] 채팅 저장 오류로 방 처리를 멈춥니다. roomId={} error={}", roomId,
				failure.getClass().getSimpleName(), failure);
		}

		private boolean pause(Duration duration) {
			try {
				Thread.sleep(duration);
				return true;
			} catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				return false;
			}
		}

		private void releaseQuietly() {
			try {
				lease.release(roomId, token);
			} catch (RuntimeException ex) {
				// 반납하지 못해도 임대가 만료되면 다른 Worker가 맡는다.
				log.warn("Persister 임대 반납 실패 roomId={}", roomId);
			}
		}
	}
}
