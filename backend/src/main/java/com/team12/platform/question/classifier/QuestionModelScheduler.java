package com.team12.platform.question.classifier;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Configuration(proxyBeanMethods = false)
@Profile("classifier & !local")
@ConditionalOnProperty(name = "qkok.ai.gms.enabled", havingValue = "true")
@ConditionalOnProperty(name = "qkok.classifier.ai.scheduling-enabled", havingValue = "true", matchIfMissing = true)
@EnableScheduling
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Slf4j
class QuestionModelScheduler {
	private final QuestionClassificationRepository repository;
	private final GmsQuestionClassificationService classifier;
	private long lastRoomId;

	@Bean(defaultCandidate = false)
	static ThreadPoolTaskScheduler questionModelTaskScheduler() {
		var scheduler = new ThreadPoolTaskScheduler();
		scheduler.setThreadNamePrefix("question-model-");
		return scheduler;
	}

	@Scheduled(fixedDelay = 250, scheduler = "questionModelTaskScheduler")
	void classifyNextRoom() {
		var nextRoom = repository.findNextRunnableRoom(lastRoomId);
		if (nextRoom.isEmpty() && lastRoomId > 0) {
			lastRoomId = 0;
			nextRoom = repository.findNextRunnableRoom(lastRoomId);
		}
		nextRoom.ifPresent(roomId -> {
			lastRoomId = roomId;
			try {
				classifier.processRoom(roomId);
			} catch (RuntimeException exception) {
				log.warn("행사 질문 분류를 다음 차례에 다시 확인합니다. roomId={} error={}", roomId,
					exception.getClass().getSimpleName());
			}
		});
	}
}
