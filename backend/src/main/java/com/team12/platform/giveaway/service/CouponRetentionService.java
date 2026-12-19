package com.team12.platform.giveaway.service;

import java.util.List;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.team12.platform.giveaway.repository.CouponRetentionRepository;
import com.team12.platform.giveaway.repository.CouponRetentionRepository.StoredImage;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 보관 기한이 지난 쿠폰 이미지를 정리한다(OPS-08, SPEC 18장).
 *
 * <p>쿠폰 행 변경과 이미지 키의 삭제 예약을 같은 트랜잭션에서 커밋하고, 객체 삭제는 {@link CouponImageDeletionService}가
 * 키마다 따로 재시도한다. 그래서 S3에서 한 객체가 계속 실패해도 다른 쿠폰의 정리는 진행된다.
 */
@Slf4j
@Service
@Profile("persister")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class CouponRetentionService {
	static final int GIVEAWAYS_PER_RUN = 50;
	static final int COUPONS_PER_BATCH = 200;

	private final CouponRetentionRepository retention;
	private final CouponImageDeletionService imageDeletions;
	private final TransactionTemplate transactions;

	/**
	 * 행사 종료 7일이 지난 미배정 쿠폰을 {@code VOID}로 바꾸고 이미지 삭제를 예약한다. 경품 하나가 실패해도 다음 경품을 처리한다.
	 *
	 * @return 이번 실행에서 {@code VOID}로 바꾼 쿠폰 수
	 */
	public int purgeUnassigned() {
		int purged = 0;
		for (long giveawayId : retention.findGiveawaysWithExpiredUnassigned(GIVEAWAYS_PER_RUN)) {
			try {
				purged += transactions.execute(status -> {
					if (retention.tryLockGiveaway(giveawayId).isEmpty()) {
						return 0;
					}
					var images = retention.lockExpiredUnassigned(giveawayId, COUPONS_PER_BATCH);
					if (images.isEmpty()) {
						return 0;
					}
					imageDeletions.schedule(keys(images));
					return retention.voidUnassigned(ids(images));
				});
			} catch (RuntimeException ex) {
				log.warn("미배정 쿠폰 보관 정리 실패 giveawayId={}", giveawayId, ex);
			}
		}
		return purged;
	}

	/**
	 * 배정된 쿠폰은 만료일 30일 뒤(만료일이 없으면 행사 종료 1년 뒤) 이미지 키를 비우고 삭제를 예약한다. 행은 남긴다.
	 *
	 * @return 이번 실행에서 이미지를 비운 쿠폰 수
	 */
	public int purgeAssigned() {
		return transactions.execute(status -> {
			var images = retention.lockExpiredAssigned(COUPONS_PER_BATCH);
			if (images.isEmpty()) {
				return 0;
			}
			imageDeletions.schedule(keys(images));
			return retention.clearAssignedImages(ids(images));
		});
	}

	private static List<String> keys(List<StoredImage> images) {
		return images.stream().map(StoredImage::imageKey).toList();
	}

	private static List<Long> ids(List<StoredImage> images) {
		return images.stream().map(StoredImage::id).toList();
	}
}
