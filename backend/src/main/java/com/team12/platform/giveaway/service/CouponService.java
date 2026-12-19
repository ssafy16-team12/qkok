package com.team12.platform.giveaway.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.InputStreamSource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.team12.platform.giveaway.coupon.CouponCode;
import com.team12.platform.giveaway.coupon.CouponImageType;
import com.team12.platform.giveaway.coupon.S3Service;
import com.team12.platform.giveaway.coupon.WinnerNameMask;
import com.team12.platform.giveaway.repository.CouponRepository;
import com.team12.platform.giveaway.repository.GiveawayRepository;
import com.team12.platform.giveaway.repository.GiveawayRepository.GiveawayOwnership;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 호스트의 쿠폰 등록, 재고 확인, 배정 전 삭제(GIFT-01·02·03).
 *
 * <p>S3 업로드는 DB 잠금 밖에서 먼저 하고, 경품 행을 잠근 짧은 트랜잭션에서 상태를 다시 확인한 뒤 행을 넣는다.
 * DB에 남지 않은 객체(중복 코드, 실패한 트랜잭션)와 삭제한 쿠폰의 객체는 트랜잭션이 끝난 뒤 지운다.
 */
@Slf4j
@Service
@Profile("api")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class CouponService {
	static final int MAX_COUPONS_PER_REQUEST = 20;
	static final long MAX_IMAGE_BYTES = 5L * 1024 * 1024;

	private final GiveawayRepository giveaways;
	private final CouponRepository coupons;
	private final ObjectProvider<S3Service> couponImages;
	private final TransactionTemplate transactions;

	/**
	 * 이미지와 코드를 같은 순서로 짝지어 등록한다. 이미 있거나 요청 안에서 겹치는 코드는 등록하지 않고
	 * {@code duplicates}로 돌려준다.
	 *
	 * @throws com.team12.platform.common.exception.ApiException 입력 오류 400·413·415, 경품 없음 404,
	 *     호스트 아님 403, 진행 중 선착순 409, 모두 중복이면 409 {@code DUPLICATE_COUPON}
	 */
	public RegisteredCoupons register(long userId, long giveawayId, List<CouponUpload> uploads, Instant expiresAt) {
		validate(uploads, expiresAt);
		ensureCanChange(giveaways.findOwnership(giveawayId).orElseThrow(GiveawayErrors::notFound), userId);

		var pending = new ArrayList<PendingCoupon>();
		var duplicates = new ArrayList<String>();
		var existing = coupons.findExistingCodes(uploads.stream().map(upload -> hash(upload.code())).toList());
		var seen = new HashSet<String>();
		for (var upload : uploads) {
			String codeHash = hash(upload.code());
			if (existing.contains(codeHash) || !seen.add(codeHash)) {
				duplicates.add(upload.fileName());
			} else {
				pending.add(new PendingCoupon(upload, codeHash, imageType(upload)));
			}
		}

		var uploadedKeys = new ArrayList<String>();
		var created = new ArrayList<Long>();
		var rejectedKeys = new ArrayList<String>();
		try {
			for (var coupon : pending) {
				uploadedKeys.add(storage().upload(coupon.upload().content(), coupon.upload().size(),
					coupon.type().contentType()));
			}
			transactions.executeWithoutResult(status -> {
				ensureCanChange(giveaways.lockForCouponChange(giveawayId).orElseThrow(GiveawayErrors::notFound),
					userId);
				for (int i = 0; i < pending.size(); i++) {
					var coupon = pending.get(i);
					String key = uploadedKeys.get(i);
					coupons.insertIfCodeAbsent(giveawayId, coupon.codeHash(), key, expiresAt)
						.ifPresentOrElse(created::add, () -> {
							// 사전 확인 뒤 다른 요청이 같은 코드를 먼저 넣었다.
							duplicates.add(coupon.upload().fileName());
							rejectedKeys.add(key);
						});
				}
			});
		} catch (RuntimeException ex) {
			uploadedKeys.forEach(this::deleteImageQuietly);
			throw ex;
		}
		rejectedKeys.forEach(this::deleteImageQuietly);
		if (created.isEmpty()) {
			throw GiveawayErrors.duplicateCoupon();
		}
		return new RegisteredCoupons(List.copyOf(created), List.copyOf(duplicates));
	}

	@Transactional(readOnly = true)
	public CouponStock findStock(long userId, long giveawayId) {
		var giveaway = giveaways.findOwnership(giveawayId).orElseThrow(GiveawayErrors::notFound);
		if (giveaway.hostId() != userId) {
			throw GiveawayErrors.notHost();
		}
		var items = coupons.findByGiveaway(giveawayId).stream()
			.map(row -> new CouponItem(row.id(), row.status(),
				row.winnerNickname() == null ? null : WinnerNameMask.mask(row.winnerNickname()), row.expiresAt()))
			.toList();
		return new CouponStock(coupons.countAvailable(giveawayId), items);
	}

	/**
	 * 배정 전({@code AVAILABLE}) 쿠폰과 그 이미지를 지운다. 경품 행을 먼저 잠가 배정·선착순 시작과 순서를 맞춘다.
	 */
	public void delete(long userId, long couponId) {
		long giveawayId = coupons.findGiveawayId(couponId).orElseThrow(GiveawayErrors::notFound);
		String imageKey = transactions.execute(status -> {
			ensureCanChange(giveaways.lockForCouponChange(giveawayId).orElseThrow(GiveawayErrors::notFound), userId);
			var coupon = coupons.lock(couponId, giveawayId).orElseThrow(GiveawayErrors::notFound);
			if (!"AVAILABLE".equals(coupon.status()) || !coupons.deleteAvailable(couponId)) {
				throw GiveawayErrors.invalidState("배정 전 쿠폰만 삭제할 수 있습니다.");
			}
			return coupon.imageKey();
		});
		if (imageKey != null) {
			deleteImageQuietly(imageKey);
		}
	}

	private void validate(List<CouponUpload> uploads, Instant expiresAt) {
		if (uploads == null || uploads.isEmpty() || uploads.size() > MAX_COUPONS_PER_REQUEST) {
			throw GiveawayErrors.validation("files");
		}
		if (expiresAt != null && !expiresAt.isAfter(Instant.now())) {
			throw GiveawayErrors.validation("expiresAt");
		}
		for (var upload : uploads) {
			if (CouponCode.hash(upload.code()).isEmpty()) {
				throw GiveawayErrors.validation("codes");
			}
			if (upload.size() <= 0) {
				throw GiveawayErrors.unsupportedImage();
			}
			if (upload.size() > MAX_IMAGE_BYTES) {
				throw GiveawayErrors.fileTooLarge();
			}
		}
	}

	private static void ensureCanChange(GiveawayOwnership giveaway, long userId) {
		if (giveaway.hostId() != userId) {
			throw GiveawayErrors.notHost();
		}
		if (giveaway.firstComeInProgress()) {
			throw GiveawayErrors.firstComeInProgress();
		}
	}

	private static String hash(String code) {
		return CouponCode.hash(code).orElseThrow(() -> GiveawayErrors.validation("codes"));
	}

	private static CouponImageType imageType(CouponUpload upload) {
		return CouponImageType.detect(upload.content()).orElseThrow(GiveawayErrors::unsupportedImage);
	}

	private S3Service storage() {
		var storage = couponImages.getIfAvailable();
		if (storage == null) {
			throw new IllegalStateException("쿠폰 이미지 저장소가 설정되지 않았습니다.");
		}
		return storage;
	}

	private void deleteImageQuietly(String key) {
		try {
			storage().delete(key);
		} catch (RuntimeException ex) {
			// 비공개 객체만 남으므로 응답은 유지하고, 보관 기한 정리(OPS-08)나 운영 확인으로 지운다.
			log.warn("쿠폰 이미지 정리 실패 key={}", key, ex);
		}
	}

	/**
	 * @param fileName 중복 응답에 돌려줄 원본 파일 이름
	 * @param content 업로드 재시도 때 다시 열 수 있는 이미지 본문
	 */
	public record CouponUpload(String fileName, InputStreamSource content, long size, String code) {
	}

	public record RegisteredCoupons(List<Long> createdIds, List<String> duplicateFileNames) {
	}

	public record CouponStock(int availableCount, List<CouponItem> coupons) {
	}

	public record CouponItem(long couponId, String status, String assignedTo, Instant expiresAt) {
	}

	private record PendingCoupon(CouponUpload upload, String codeHash, CouponImageType type) {
	}
}
