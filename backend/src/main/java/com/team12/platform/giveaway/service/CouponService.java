package com.team12.platform.giveaway.service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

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

/**
 * 호스트의 쿠폰 등록, 재고 확인, 배정 전 삭제(GIFT-01·02·03).
 *
 * <p>업로드할 이미지 키는 업로드 전에 삭제 예정 목록에 남기고, 쿠폰 행에 연결된 키만 목록에서 뺀다. 중복 코드, 실패한 업로드나
 * 트랜잭션, 삭제한 쿠폰의 이미지는 목록에 남아 있어 객체 삭제가 실패해도 persister Worker가 다시 지운다.
 */
@Service
@Profile("api")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class CouponService {
	static final int MAX_COUPONS_PER_REQUEST = 20;
	static final long MAX_IMAGE_BYTES = 5L * 1024 * 1024;
	/** 업로드부터 등록 커밋까지 정리 작업이 키를 건드리지 않도록 두는 시간 */
	static final Duration UPLOAD_GRACE = Duration.ofHours(1);

	private final GiveawayRepository giveaways;
	private final CouponRepository coupons;
	private final CouponImageDeletionService imageDeletions;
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
				pending.add(new PendingCoupon(upload, codeHash, decodableImageType(upload),
					UUID.randomUUID().toString()));
			}
		}

		var keys = pending.stream().map(PendingCoupon::imageKey).toList();
		var created = new ArrayList<Long>();
		var rejectedKeys = new ArrayList<String>();
		if (!keys.isEmpty()) {
			imageDeletions.reserveForUpload(keys, UPLOAD_GRACE);
		}
		try {
			for (var coupon : pending) {
				storage().upload(coupon.imageKey(), coupon.upload().content(), coupon.upload().size(),
					coupon.type().contentType());
			}
			transactions.executeWithoutResult(status -> {
				ensureCanChange(giveaways.lockForCouponChange(giveawayId).orElseThrow(GiveawayErrors::notFound),
					userId);
				for (var coupon : pending) {
					var couponId = coupons.insertIfCodeAbsent(giveawayId, coupon.codeHash(), coupon.imageKey(),
						expiresAt);
					if (couponId.isEmpty()) {
						// 사전 확인 뒤 다른 요청이 같은 코드를 먼저 넣었다. 이미지는 삭제 예정에 남겨 지운다.
						duplicates.add(coupon.upload().fileName());
						rejectedKeys.add(coupon.imageKey());
					} else if (imageDeletions.claimUploaded(coupon.imageKey())) {
						created.add(couponId.get());
					} else {
						throw new IllegalStateException("업로드한 쿠폰 이미지가 등록 전에 정리되었습니다.");
					}
				}
			});
		} catch (RuntimeException ex) {
			imageDeletions.deleteNowOrLater(keys);
			throw ex;
		}
		imageDeletions.deleteNowOrLater(rejectedKeys);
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
		var stock = coupons.findStock(giveawayId);
		var items = stock.coupons().stream()
			.map(row -> new CouponItem(row.id(), row.status(),
				row.winnerNickname() == null ? null : WinnerNameMask.mask(row.winnerNickname()), row.expiresAt()))
			.toList();
		return new CouponStock(stock.availableCount(), items);
	}

	/**
	 * 배정 전({@code AVAILABLE}) 쿠폰과 그 이미지를 지운다. 경품 행을 먼저 잠가 배정·선착순 시작과 순서를 맞추고,
	 * 행 삭제와 같은 트랜잭션에서 이미지 키를 삭제 예정으로 남긴다.
	 */
	public void delete(long userId, long couponId) {
		long giveawayId = coupons.findGiveawayId(couponId).orElseThrow(GiveawayErrors::notFound);
		String imageKey = transactions.execute(status -> {
			ensureCanChange(giveaways.lockForCouponChange(giveawayId).orElseThrow(GiveawayErrors::notFound), userId);
			var coupon = coupons.lock(couponId, giveawayId).orElseThrow(GiveawayErrors::notFound);
			if (!"AVAILABLE".equals(coupon.status()) || !coupons.deleteAvailable(couponId)) {
				throw GiveawayErrors.invalidState("배정 전 쿠폰만 삭제할 수 있습니다.");
			}
			imageDeletions.schedule(List.of(coupon.imageKey()));
			return coupon.imageKey();
		});
		imageDeletions.deleteNowOrLater(List.of(imageKey));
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

	private static CouponImageType decodableImageType(CouponUpload upload) {
		var type = CouponImageType.detect(upload.content()).orElseThrow(GiveawayErrors::unsupportedImage);
		if (!type.canDecode(upload.content())) {
			throw GiveawayErrors.unsupportedImage();
		}
		return type;
	}

	private S3Service storage() {
		var storage = couponImages.getIfAvailable();
		if (storage == null) {
			throw new IllegalStateException("쿠폰 이미지 저장소가 설정되지 않았습니다.");
		}
		return storage;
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

	private record PendingCoupon(CouponUpload upload, String codeHash, CouponImageType type, String imageKey) {
	}
}
