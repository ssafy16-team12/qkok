package com.team12.platform.giveaway.coupon;

import java.util.function.IntSupplier;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.team12.platform.giveaway.service.CouponImageDeletionService;
import com.team12.platform.giveaway.service.CouponRetentionService;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * persister Worker에서 쿠폰 이미지 보관 기한 정리와 밀린 객체 삭제를 주기적으로 실행한다. 쿠폰 저장소가 켜진 환경에서만 등록된다.
 * 단계마다 실패를 따로 처리해 한 단계의 오류가 다른 단계를 막지 않게 하고, 남은 대상은 다음 주기에 이어서 처리한다.
 */
@Slf4j
@Component
@EnableScheduling
@Profile("persister")
@ConditionalOnProperty(prefix = "qkok.coupon-storage", name = "enabled", havingValue = "true")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class CouponImageRetentionWorker {
	static final int DELETIONS_PER_RUN = 500;

	private final CouponRetentionService retention;
	private final CouponImageDeletionService imageDeletions;

	@Scheduled(initialDelayString = "PT1M", fixedDelayString = "${qkok.coupon-retention.interval:PT1H}")
	void purgeExpiredImages() {
		int voided = run("미배정 쿠폰 VOID", retention::purgeUnassigned);
		int cleared = run("배정 쿠폰 이미지 비우기", retention::purgeAssigned);
		int deleted = run("이미지 객체 삭제", () -> imageDeletions.processDue(DELETIONS_PER_RUN));
		if (voided + cleared + deleted > 0) {
			log.info("쿠폰 이미지 보관 정리 미배정 VOID={} 배정 이미지 비움={} 객체 삭제={}", voided, cleared, deleted);
		}
	}

	private static int run(String step, IntSupplier task) {
		try {
			return task.getAsInt();
		} catch (RuntimeException ex) {
			// 다음 주기에 같은 대상을 다시 처리한다.
			log.warn("쿠폰 이미지 보관 정리 단계 실패 step={}", step, ex);
			return 0;
		}
	}
}
