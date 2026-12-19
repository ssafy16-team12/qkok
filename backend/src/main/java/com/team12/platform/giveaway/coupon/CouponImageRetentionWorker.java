package com.team12.platform.giveaway.coupon;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.team12.platform.giveaway.service.CouponRetentionService;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * persister Worker에서 쿠폰 이미지 보관 기한 정리를 주기적으로 실행한다. 쿠폰 저장소가 켜진 환경에서만 등록된다.
 * 한 번에 처리하지 못한 쿠폰은 다음 주기에 이어서 처리한다.
 */
@Slf4j
@Component
@EnableScheduling
@Profile("persister")
@ConditionalOnProperty(prefix = "qkok.coupon-storage", name = "enabled", havingValue = "true")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class CouponImageRetentionWorker {
	private final CouponRetentionService retention;

	@Scheduled(initialDelayString = "PT1M", fixedDelayString = "${qkok.coupon-retention.interval:PT1H}")
	void purgeExpiredImages() {
		try {
			int voided = retention.purgeUnassigned();
			int cleared = retention.purgeAssigned();
			if (voided + cleared > 0) {
				log.info("쿠폰 이미지 보관 정리 미배정 VOID={} 배정 이미지 삭제={}", voided, cleared);
			}
		} catch (RuntimeException ex) {
			// 다음 주기에 같은 대상을 다시 처리한다.
			log.warn("쿠폰 이미지 보관 정리 실패", ex);
		}
	}
}
