package com.team12.platform.giveaway.service;

import java.time.Duration;
import java.util.Collection;
import java.util.List;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.team12.platform.giveaway.coupon.S3Service;
import com.team12.platform.giveaway.repository.CouponImageDeletionRepository;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 쿠폰 이미지 객체 삭제. 키를 {@code coupon_image_deletions}에 먼저 남기고, 객체 삭제에 성공한 뒤에만 지운다.
 * 바로 지우지 못한 키는 persister Worker가 키마다 따로 재시도하므로 한 객체의 실패가 다른 정리를 막지 않는다.
 */
@Slf4j
@Service
@Profile({"api", "persister"})
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class CouponImageDeletionService {
	private final CouponImageDeletionRepository deletions;
	private final ObjectProvider<S3Service> couponImages;
	private final TransactionTemplate transactions;

	/**
	 * 호출자의 트랜잭션 안에서 삭제 예정으로 남긴다. 쿠폰 행 변경과 함께 커밋되어야 키를 잃지 않는다.
	 */
	public void schedule(Collection<String> imageKeys) {
		deletions.schedule(imageKeys, Duration.ZERO);
	}

	/**
	 * 업로드 전에 키를 남긴다. 등록이 끝날 때까지 정리 작업이 건드리지 않도록 {@code grace}만큼 늦춘다.
	 */
	public void reserveForUpload(Collection<String> imageKeys, Duration grace) {
		transactions.executeWithoutResult(status -> deletions.schedule(imageKeys, grace));
	}

	/**
	 * 업로드한 이미지가 쿠폰 행에 연결되었으니 삭제 예정에서 뺀다. 쿠폰 INSERT와 같은 트랜잭션에서 호출한다.
	 *
	 * @return false면 등록이 늦어지는 사이 정리 작업이 이미 객체를 지운 것이므로 등록을 되돌려야 한다.
	 */
	public boolean claimUploaded(String imageKey) {
		return deletions.remove(imageKey);
	}

	/**
	 * 삭제 예정에 남긴 키를 지금 지워 본다. 실패하면 키가 남아 Worker가 다시 시도한다.
	 */
	public void deleteNowOrLater(Collection<String> imageKeys) {
		for (String key : imageKeys) {
			try {
				storage().delete(key);
				deletions.remove(key);
			} catch (RuntimeException ex) {
				log.warn("쿠폰 이미지 삭제를 다음 정리로 미룸 key={}", key, ex);
			}
		}
	}

	/**
	 * 시도할 때가 된 키를 하나씩 지운다. 실패한 키는 다음 시도 시각을 늦추고 나머지 키를 계속 처리한다.
	 *
	 * @return 이번 실행에서 지운 객체 수
	 */
	public int processDue(int limit) {
		int deleted = 0;
		List<String> due = deletions.findDue(limit);
		for (String key : due) {
			try {
				Boolean done = transactions.execute(status -> {
					if (!deletions.tryLockDue(key)) {
						return false;
					}
					storage().delete(key);
					return deletions.remove(key);
				});
				if (Boolean.TRUE.equals(done)) {
					deleted++;
				}
			} catch (RuntimeException ex) {
				log.warn("쿠폰 이미지 삭제 실패, 나중에 다시 시도 key={}", key, ex);
				transactions.executeWithoutResult(status -> deletions.postpone(key));
			}
		}
		return deleted;
	}

	private S3Service storage() {
		var storage = couponImages.getIfAvailable();
		if (storage == null) {
			throw new IllegalStateException("쿠폰 이미지 저장소가 설정되지 않았습니다.");
		}
		return storage;
	}
}
