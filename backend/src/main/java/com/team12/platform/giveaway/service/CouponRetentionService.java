package com.team12.platform.giveaway.service;

import java.util.List;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.team12.platform.giveaway.coupon.S3Service;
import com.team12.platform.giveaway.repository.CouponRetentionRepository;
import com.team12.platform.giveaway.repository.CouponRetentionRepository.StoredImage;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * 보관 기한이 지난 쿠폰 이미지를 지운다(OPS-08, SPEC 18장).
 *
 * <p>행을 잠근 트랜잭션 안에서 S3 객체를 먼저 지우고 DB를 바꾼다. S3나 DB가 중간에 실패하면 DB는 롤백되어 키가 남고,
 * 다음 주기에 같은 키를 다시 지운다(없는 객체 삭제도 성공으로 처리된다). 반대 순서면 키를 잃은 객체가 남을 수 있다.
 */
@Service
@Profile("persister")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class CouponRetentionService {
	static final int GIVEAWAYS_PER_RUN = 50;
	static final int COUPONS_PER_BATCH = 200;

	private final CouponRetentionRepository retention;
	private final ObjectProvider<S3Service> couponImages;
	private final TransactionTemplate transactions;

	/**
	 * 행사 종료 7일이 지난 미배정 쿠폰의 이미지를 지우고 {@code VOID}로 바꾼다.
	 *
	 * @return 이번 실행에서 {@code VOID}로 바꾼 쿠폰 수
	 */
	public int purgeUnassigned() {
		int purged = 0;
		for (long giveawayId : retention.findGiveawaysWithExpiredUnassigned(GIVEAWAYS_PER_RUN)) {
			purged += transactions.execute(status -> {
				if (retention.tryLockGiveaway(giveawayId).isEmpty()) {
					return 0;
				}
				var images = retention.lockExpiredUnassigned(giveawayId, COUPONS_PER_BATCH);
				if (images.isEmpty()) {
					return 0;
				}
				deleteObjects(images);
				return retention.voidUnassigned(ids(images));
			});
		}
		return purged;
	}

	/**
	 * 배정된 쿠폰은 만료일 30일 뒤(만료일이 없으면 행사 종료 1년 뒤) 이미지만 지우고 행은 남긴다.
	 *
	 * @return 이번 실행에서 이미지를 지운 쿠폰 수
	 */
	public int purgeAssigned() {
		return transactions.execute(status -> {
			var images = retention.lockExpiredAssigned(COUPONS_PER_BATCH);
			if (images.isEmpty()) {
				return 0;
			}
			deleteObjects(images);
			return retention.clearAssignedImages(ids(images));
		});
	}

	private void deleteObjects(List<StoredImage> images) {
		var storage = couponImages.getIfAvailable();
		if (storage == null) {
			throw new IllegalStateException("쿠폰 이미지 저장소가 설정되지 않았습니다.");
		}
		images.forEach(image -> storage.delete(image.imageKey()));
	}

	private static List<Long> ids(List<StoredImage> images) {
		return images.stream().map(StoredImage::id).toList();
	}
}
