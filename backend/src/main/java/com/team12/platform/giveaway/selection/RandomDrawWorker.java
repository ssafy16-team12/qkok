package com.team12.platform.giveaway.selection;

import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.team12.platform.giveaway.repository.RandomDrawRepository;

import lombok.extern.slf4j.Slf4j;

/**
 * 마감 뒤 자동 추첨과 재시도(PRIZE-10). 1초마다 마감된 랜덤 경품을 찾아 추첨한다. 저장이 마감 경계에 닿지 않았으면
 * 다음 주기에 다시 시도하고, 기다린 시간이 길어지면 경보 로그를 남긴다(PRIZE-11). 행사 종료나 Worker 재시작 뒤에도
 * DB의 {@code CLOSED} 상태로 이어서 처리한다.
 *
 * <p>한 번에 {@value #GIVEAWAYS_PER_RUN}개씩 ID 순으로 이어서 조회하고 끝에 닿으면 처음부터 다시 본다. 앞쪽 경품이 계속
 * 저장을 기다리거나 실패해도 다른 방의 경품이 밀리지 않게 하기 위해서다.
 */
@Slf4j
@Component
@EnableScheduling
@Profile("persister")
@ConditionalOnProperty(name = "qkok.giveaway.draw.enabled", havingValue = "true", matchIfMissing = true)
public class RandomDrawWorker {
	static final int GIVEAWAYS_PER_RUN = 50;

	private final RandomDrawRepository draws;
	private final RandomDrawService drawService;
	private final Duration alertAfter;
	private final Map<Long, Long> waitingSince = new ConcurrentHashMap<>();
	private final Set<Long> seenThisCycle = new HashSet<>();
	private long afterId;

	RandomDrawWorker(RandomDrawRepository draws, RandomDrawService drawService,
		@Value("${qkok.giveaway.draw.alert-after:30s}")
		Duration alertAfter) {
		this.draws = draws;
		this.drawService = drawService;
		this.alertAfter = alertAfter;
	}

	@Scheduled(fixedDelayString = "${qkok.giveaway.draw.interval:1s}")
	synchronized void drawClosedGiveaways() {
		List<Long> targets;
		try {
			targets = draws.findClosedRandomIds(afterId, GIVEAWAYS_PER_RUN);
		} catch (RuntimeException ex) {
			log.warn("마감된 랜덤 경품 조회를 다시 시도합니다. error={}", ex.getClass().getSimpleName());
			return;
		}
		for (long giveawayId : targets) {
			seenThisCycle.add(giveawayId);
			try {
				if (drawService.draw(giveawayId) == RandomDrawService.Outcome.NOT_READY) {
					warnIfWaitingLong(giveawayId);
				} else {
					waitingSince.remove(giveawayId);
				}
			} catch (RuntimeException ex) {
				log.warn("랜덤 추첨을 다음 주기에 다시 시도합니다. giveawayId={}", giveawayId, ex);
			}
		}
		if (targets.size() < GIVEAWAYS_PER_RUN) {
			// 한 바퀴를 다 봤다. 다시 처음부터 보고, 이번 바퀴에 없던(취소 등) 경품의 대기 기록은 지운다.
			waitingSince.keySet().retainAll(seenThisCycle);
			seenThisCycle.clear();
			afterId = 0;
		} else {
			afterId = targets.getLast();
		}
	}

	private void warnIfWaitingLong(long giveawayId) {
		long now = System.nanoTime();
		long since = waitingSince.computeIfAbsent(giveawayId, id -> now);
		if (Duration.ofNanos(now - since).compareTo(alertAfter) >= 0) {
			log.warn("랜덤 추첨이 채팅 저장 완료를 오래 기다리고 있습니다. giveawayId={} waited={}s", giveawayId,
				Duration.ofNanos(now - since).toSeconds());
			// 같은 경품의 경보는 기다린 시간이 다시 한도를 넘을 때 남긴다.
			waitingSince.put(giveawayId, now);
		}
	}
}
