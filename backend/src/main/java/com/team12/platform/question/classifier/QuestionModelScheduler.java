package com.team12.platform.question.classifier;

import java.util.Set;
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
	private final Set<Long> activeRooms = ConcurrentHashMap.newKeySet();
	private long lastRoomId;

	QuestionModelScheduler(QuestionClassificationRepository repository, GmsQuestionClassificationService classifier,
		@Qualifier("questionModelWorkers")
		ThreadPoolTaskExecutor roomWorkers) {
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
		int maxConcurrentRooms) {
		Assert.isTrue(maxConcurrentRooms > 0, "질문 분류 동시 행사 수는 1 이상이어야 합니다.");
		var workers = new ThreadPoolTaskExecutor();
		workers.setCorePoolSize(maxConcurrentRooms);
		workers.setMaxPoolSize(maxConcurrentRooms);
		workers.setQueueCapacity(maxConcurrentRooms);
		workers.setThreadNamePrefix("question-room-");
		workers.setStrictEarlyShutdown(true);
		return workers;
	}

	@Scheduled(fixedDelay = 250, scheduler = "questionModelTaskScheduler")
	void dispatchReadyRooms() {
		int available = roomWorkers.getMaxPoolSize() - activeRooms.size();
		for (int slot = 0; slot < available; slot++) {
			var running = Set.copyOf(activeRooms);
			var nextRoom = repository.findNextRunnableRoom(lastRoomId, running);
			if (nextRoom.isEmpty() && lastRoomId > 0) {
				lastRoomId = 0;
				nextRoom = repository.findNextRunnableRoom(lastRoomId, running);
			}
			if (nextRoom.isEmpty()) {
				return;
			}
			lastRoomId = nextRoom.get();
			submit(lastRoomId);
		}
	}

	private void submit(long roomId) {
		activeRooms.add(roomId);
		try {
			roomWorkers.execute(() -> classify(roomId));
		} catch (TaskRejectedException exception) {
			activeRooms.remove(roomId);
			log.warn("행사 질문 분류 실행을 다음 차례에 다시 시도합니다. roomId={}", roomId);
		}
	}

	private void classify(long roomId) {
		try {
			classifier.processRoom(roomId);
		} catch (RuntimeException exception) {
			log.warn("행사 질문 분류를 다음 차례에 다시 확인합니다. roomId={} error={}", roomId,
				exception.getClass().getSimpleName());
		} finally {
			activeRooms.remove(roomId);
		}
	}
}
