package com.team12.platform.question.classifier;

import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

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
	private final QuestionGroupPlacementRepository groups;
	private final Map<UUID, Long> activeBatches = new ConcurrentHashMap<>();
	private long lastRoomId;

	QuestionModelScheduler(QuestionClassificationRepository repository, GmsQuestionClassificationService classifier,
		QuestionGroupPlacementRepository groups,
		@Qualifier("questionModelWorkers")
		ThreadPoolTaskExecutor roomWorkers) {
		this.repository = repository;
		this.groups = groups;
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
				// 벡터 저장 직후 워커가 멈춘 경우에도 외부 호출 없이 이어서 편입합니다.
				groups.placeReady(work.roomId());
			} else {
				classifier.reserve(work.roomId(), work.stage()).ifPresent(this::submit);
			}
		}
	}

	private void submit(Work work) {
		var batch = work.batch();
		activeBatches.put(batch.token(), batch.roomId());
		try {
			roomWorkers.execute(() -> classify(work));
		} catch (TaskRejectedException exception) {
			activeBatches.remove(batch.token());
			repository.releaseUnstarted(batch);
			log.warn("행사 질문 분류 실행을 다음 차례에 다시 시도합니다. roomId={}", batch.roomId());
		}
	}

	private void classify(Work work) {
		var batch = work.batch();
		try {
			classifier.process(work);
			groups.placeReady(batch.roomId());
		} catch (RuntimeException exception) {
			log.warn("행사 질문 분류를 다음 차례에 다시 확인합니다. roomId={} error={}", batch.roomId(),
				exception.getClass().getSimpleName());
		} finally {
			activeBatches.remove(batch.token());
		}
	}
}
