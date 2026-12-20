package com.team12.platform.question.classifier;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.util.Assert;

import com.team12.platform.question.classifier.QuestionClassificationBatchService.Work;

import lombok.extern.slf4j.Slf4j;

@Configuration(proxyBeanMethods = false)
@Profile("classifier & !local")
@ConditionalOnProperty(name = "qkok.ai.gms.enabled", havingValue = "true")
@ConditionalOnProperty(name = "qkok.classifier.ai.scheduling-enabled", havingValue = "true", matchIfMissing = true)
@EnableScheduling
@Slf4j
class QuestionModelScheduler {
	private final QuestionClassificationRepository repository;
	private final GmsQuestionClassificationService classifier;
	private final ThreadPoolTaskExecutor roomWorkers;
	private final ThreadPoolTaskScheduler dispatcher;
	private final AtomicBoolean dispatchQueued = new AtomicBoolean();
	private final Map<UUID, Long> activeBatches = new ConcurrentHashMap<>();
	private long lastRoomId;

	QuestionModelScheduler(QuestionClassificationRepository repository, GmsQuestionClassificationService classifier,
		@Qualifier("questionModelWorkers")
		ThreadPoolTaskExecutor roomWorkers,
		@Qualifier("questionModelTaskScheduler")
		ThreadPoolTaskScheduler dispatcher) {
		this.dispatcher = dispatcher;
		this.repository = repository;
		this.classifier = classifier;
		this.roomWorkers = roomWorkers;
	}

	@Bean(defaultCandidate = false)
	static ThreadPoolTaskScheduler questionModelTaskScheduler() {
		var scheduler = new ThreadPoolTaskScheduler();
		scheduler.setThreadNamePrefix("question-model-");
		return scheduler;
	}

	@Bean(defaultCandidate = false)
	static ThreadPoolTaskExecutor questionModelWorkers(
		@Value("${qkok.classifier.ai.max-concurrent-rooms}")
		int maxConcurrentBatches) {
		Assert.isTrue(maxConcurrentBatches > 0, "질문 분류 동시 묶음 수는 1 이상이어야 합니다.");
		var workers = new ThreadPoolTaskExecutor();
		workers.setCorePoolSize(maxConcurrentBatches);
		workers.setMaxPoolSize(maxConcurrentBatches);
		workers.setQueueCapacity(maxConcurrentBatches);
		workers.setThreadNamePrefix("question-room-");
		workers.setStrictEarlyShutdown(true);
		return workers;
	}

	@Scheduled(fixedDelay = 250, scheduler = "questionModelTaskScheduler")
	void dispatchReadyRooms() {
		var assigned = new ArrayList<>(activeBatches.values());
		int available = roomWorkers.getMaxPoolSize() - assigned.size();
		var buffered = new HashSet<Long>();
		for (int slot = 0; slot < available; slot++) {
			var next = repository.findNextRunnableRoom(lastRoomId, assigned);
			if (next.isEmpty()) {
				return;
			}
			var work = next.get();
			lastRoomId = work.roomId();
			// 잠금 경합으로 선점하지 못해도 이번 순회에서는 다른 행사에 기회를 줍니다.
			assigned.add(lastRoomId);
			if (work.buffered()) {
				// 재시작 후의 재판정도 배정 스레드를 막지 않는다.
				if (buffered.add(work.roomId())) {
					submit(work.roomId(), Optional.empty());
				}
			} else {
				classifier.reserve(work.roomId(), work.stage())
					.ifPresent(batch -> submit(work.roomId(), Optional.of(batch)));
			}
		}
	}

	private void submit(long roomId, Optional<Work> work) {
		UUID token = work.map(item -> item.batch().token()).orElseGet(UUID::randomUUID);
		activeBatches.put(token, roomId);
		try {
			roomWorkers.execute(() -> {
				try {
					work.ifPresent(classifier::process);
					classifier.placeReady(roomId);
				} catch (RuntimeException exception) {
					log.warn("행사 질문 분류를 다음 차례에 다시 확인합니다. roomId={} error={}", roomId,
						exception.getClass().getSimpleName());
				} finally {
					activeBatches.remove(token);
				}
				// 실제 판별·임베딩이 끝난 경우만 깨운다. 잠금 경합과 보류 상태는 정기 순회로 복구한다.
				if (work.isPresent()) {
					wakeDispatcher();
				}
			});
		} catch (TaskRejectedException exception) {
			activeBatches.remove(token);
			work.ifPresent(item -> repository.releaseUnstarted(item.batch()));
			log.warn("행사 질문 분류 실행을 다음 차례에 다시 시도합니다. roomId={}", roomId);
		}
	}

	// 정기 조회와 같은 단일 스레드에서 실행해 행사 순환 순서와 동시 실행 한도를 유지한다.
	private void wakeDispatcher() {
		if (!dispatchQueued.compareAndSet(false, true)) {
			return;
		}
		try {
			dispatcher.execute(() -> {
				dispatchQueued.set(false);
				dispatchReadyRooms();
			});
		} catch (TaskRejectedException stopping) {
			dispatchQueued.set(false);
		}
	}
}
