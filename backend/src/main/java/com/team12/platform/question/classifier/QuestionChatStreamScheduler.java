package com.team12.platform.question.classifier;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import com.team12.platform.question.classifier.QuestionChatStreamConsumer.RoomStream;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Configuration(proxyBeanMethods = false)
@Profile("classifier")
@ConditionalOnProperty(name = "qkok.classifier.stream.scheduling-enabled", havingValue = "true", matchIfMissing = true)
@EnableScheduling
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Slf4j
class QuestionChatStreamScheduler {
	private static final Duration CHECK_PERSISTED_AFTER = Duration.ofMillis(250);
	private static final Duration RECOVER_ABANDONED_AFTER = Duration.ofSeconds(30);

	static final int MAX_ROUNDS = 8;

	private final QuestionChatStreamConsumer consumer;
	private final Map<RoomStream, String> ownCursors = new LinkedHashMap<>();
	private final Map<RoomStream, String> recoveryCursors = new LinkedHashMap<>();
	private Set<RoomStream> rooms = Set.of();
	private boolean stopped;

	@Scheduled(fixedDelay = 1000)
	synchronized void refreshRooms() {
		if (stopped) {
			return;
		}
		try {
			rooms = consumer.discoverRooms();
		} catch (DataAccessException exception) {
			log.warn("채팅 분류 대상 Stream 조회를 재시도합니다. error={}", exception.getClass().getSimpleName());
		}
	}

	@Scheduled(fixedDelay = 250)
	synchronized void readAndCheckPersistence() {
		if (stopped) {
			return;
		}
		ownCursors.keySet().retainAll(rooms);
		var active = new LinkedHashSet<>(rooms);
		for (int round = 0; round < MAX_ROUNDS && !active.isEmpty(); round++) {
			// 한 방에 새 항목이 몰려도 다른 방과 차례를 나눈다. 밀린 PEL도 같은 방식으로 소진한다.
			active.removeIf(room -> !readRound(room));
		}
	}

	private boolean readRound(RoomStream room) {
		try {
			boolean more = consumer.readNew(room);
			retry(room, ownCursors, CHECK_PERSISTED_AFTER, true);
			return more || ownCursors.containsKey(room);
		} catch (DataAccessException exception) {
			logRedisFailure(room, exception);
			return false;
		}
	}

	@Scheduled(fixedDelay = 10000)
	synchronized void recoverAbandoned() {
		if (stopped) {
			return;
		}
		var current = rooms;
		recoveryCursors.keySet().retainAll(current);
		for (var room : current) {
			try {
				retry(room, recoveryCursors, RECOVER_ABANDONED_AFTER, false);
			} catch (DataAccessException exception) {
				logRedisFailure(room, exception);
			}
		}
	}

	// Redis 연결 팩토리가 종료되기 전에 현재 작업을 끝내고 새 실행을 막습니다.
	@EventListener(ContextClosedEvent.class)
	synchronized void stopPolling() {
		stopped = true;
	}

	private void retry(RoomStream room, Map<RoomStream, String> cursors, Duration idle, boolean ownOnly) {
		String after = consumer.retryPending(room, cursors.get(room), idle, ownOnly);
		if (after == null) {
			cursors.remove(room);
		} else {
			cursors.put(room, after);
		}
	}

	private static void logRedisFailure(RoomStream room, DataAccessException exception) {
		log.warn("채팅 분류 Stream 처리를 재시도합니다. roomId={} error={}",
			room.id(), exception.getClass().getSimpleName());
	}
}
