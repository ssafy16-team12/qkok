package com.team12.platform.persist;

import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

/**
 * Persister 실행 진입점. Redis 채팅 Stream 중 DB 커서보다 앞선 방을 찾아 임대를 잡고, 방마다 가상 스레드 하나로
 * {@link ChatBatchPersister}를 반복한다. 새 채팅이 한동안 없거나 임대를 잃으면 방 처리를 끝내고 임대를 반납한다.
 *
 * <p>임대 연장은 전용 스케줄러({@value #LEASE_SCHEDULER})에서 실행한다. 기본 스케줄러를 함께 쓰는 방 탐색·질문 분류가
 * 길어져도 연장이 밀려 임대가 만료되지 않게 하려는 것이다.
 *
 * <p>종료할 때는 새 묶음을 시작하지 않고 진행 중인 묶음을 끝낸 뒤 임대를 반납한다(SPEC 17장 종료 순서).
 */
@Slf4j
@Component
@EnableScheduling
@Profile("persister")
@ConditionalOnProperty(name = "qkok.persister.enabled", havingValue = "true", matchIfMissing = true)
public class ChatPersistWorker implements SmartLifecycle {
	static final String LEASE_SCHEDULER = "persisterLeaseScheduler";

	private final ChatBatchPersister persister;
	private final ChatStreamReader stream;
	private final RoomCursorRepository cursors;
	private final PersisterLease lease;
	private final PersisterSettings settings;
	private final String owner = "persister-" + UUID.randomUUID();
	private final Map<Long, RoomTask> active = new ConcurrentHashMap<>();
	private final Set<Long> halted = ConcurrentHashMap.newKeySet();
	private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
	private volatile boolean running;

	ChatPersistWorker(ChatBatchPersister persister, ChatStreamReader stream, RoomCursorRepository cursors,
		PersisterLease lease, PersisterSettings settings) {
		this.persister = persister;
		this.stream = stream;
		this.cursors = cursors;
		this.lease = lease;
		this.settings = settings;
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
			latest.keySet().removeAll(active.keySet());
			latest.keySet().removeAll(halted);
			var saved = cursors.findLast(latest.keySet());
			latest.forEach((roomId, latestId) -> {
				String cursor = saved.getOrDefault(roomId, RoomCursorRepository.START);
				if (StreamIds.isAfter(latestId, cursor) && running) {
					lease.tryAcquire(roomId, owner, settings.leaseTtl()).ifPresent(token -> start(roomId, token));
				}
			});
		} catch (DataAccessException ex) {
			log.warn("Persister 대상 방 조회를 다시 시도합니다. error={}", ex.getClass().getSimpleName());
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
				long idleSince = System.nanoTime();
				while (running && !leaseLost && !Thread.currentThread().isInterrupted()) {
					var result = persistNext();
					if (result == ChatBatchPersister.BatchResult.FENCED) {
						log.warn("다른 Persister가 먼저 저장해 방 처리를 멈춥니다. roomId={}", roomId);
						return;
					}
					if (result == ChatBatchPersister.BatchResult.PERSISTED) {
						idleSince = System.nanoTime();
						continue;
					}
					if (result == null && !pause(settings.retryDelay())) {
						return;
					}
					if (result == ChatBatchPersister.BatchResult.IDLE) {
						if (Duration.ofNanos(System.nanoTime() - idleSince).compareTo(settings.idleTimeout()) > 0
							|| !pause(settings.pollInterval())) {
							return;
						}
					}
				}
			} catch (InvalidChatRecordException | DataIntegrityViolationException ex) {
				// 다시 시도해도 같은 결과인 데이터 문제다. 순번 충돌의 경보·복구 절차는 CHAT-11에서 다룬다.
				halted.add(roomId);
				log.error("저장할 수 없는 채팅 데이터로 방 처리를 멈춥니다. roomId={} error={}", roomId,
					ex.getClass().getSimpleName(), ex);
			} catch (RuntimeException ex) {
				log.warn("Persister 방 처리를 종료합니다. 다음 조회 때 다시 맡습니다. roomId={}", roomId, ex);
			} finally {
				// 이 작업의 항목과 이 획득의 임대만 정리한다.
				active.remove(roomId, this);
				releaseQuietly();
			}
		}

		/**
		 * @return 일시 오류로 실패하면 null. 묶음은 롤백되었으므로 잠시 뒤 같은 위치부터 다시 시도한다.
		 */
		private ChatBatchPersister.BatchResult persistNext() {
			try {
				return persister.persistNext(roomId);
			} catch (InvalidChatRecordException | DataIntegrityViolationException ex) {
				throw ex;
			} catch (RuntimeException ex) {
				log.warn("채팅 묶음 저장을 롤백하고 다시 시도합니다. roomId={} error={}", roomId,
					ex.getClass().getSimpleName());
				return null;
			}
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
