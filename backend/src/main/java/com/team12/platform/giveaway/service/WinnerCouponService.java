package com.team12.platform.giveaway.service;

import java.net.URI;
import java.time.Instant;
import java.util.List;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.team12.platform.giveaway.coupon.S3Service;
import com.team12.platform.giveaway.repository.GiveawayWinnerRepository;
import com.team12.platform.giveaway.repository.GiveawayWinnerRepository.WinSummary;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * 당첨자 본인의 당첨 조회, 쿠폰 원본 열기, 수령 확인. 모든 조회는 당첨자 본인 행만 읽고,
 * 다른 사용자의 당첨은 존재 여부를 숨기기 위해 없는 당첨과 같은 404로 응답한다.
 */
@Service
@Profile("api")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class WinnerCouponService {
	private static final String CLAIMED = "CLAIMED";
	private static final String COUPON_PENDING = "COUPON_PENDING";

	private final GiveawayWinnerRepository winners;
	private final ObjectProvider<S3Service> couponImages;

	@Transactional(readOnly = true)
	public List<WinSummary> findWins(long userId, Long roomId) {
		return winners.findWins(userId, roomId);
	}

	/**
	 * 본인에게 배정된 쿠폰 원본을 짧은 만료의 서명 URL로 연다.
	 *
	 * @throws com.team12.platform.common.exception.ApiException 본인 당첨이 없으면 404, 쿠폰이 없으면 409
	 */
	@Transactional(readOnly = true)
	public OpenedCoupon openCoupon(long userId, long winnerId) {
		var coupon = winners.findCouponImage(winnerId, userId).orElseThrow(GiveawayErrors::notFound);
		if (COUPON_PENDING.equals(coupon.winnerStatus())) {
			throw GiveawayErrors.invalidState("쿠폰이 지급된 뒤 열 수 있습니다.");
		}
		if (coupon.imageKey() == null) {
			// 보관 기한이 지나 이미지를 지운 쿠폰(SPEC 18장)도 여기에 해당한다.
			throw GiveawayErrors.invalidState("쿠폰 원본을 열 수 없습니다.");
		}
		return new OpenedCoupon(storage().presignedUrl(coupon.imageKey()), coupon.expiresAt());
	}

	/**
	 * 당첨자 본인의 쿠폰 수령을 확인한다. 이미 수령했으면 처음 저장한 수령 시각을 그대로 반환한다.
	 *
	 * @throws com.team12.platform.common.exception.ApiException 본인 당첨이 없으면 404, 쿠폰이 배정되지 않았으면 409
	 */
	@Transactional
	public ClaimedWin claim(long userId, long winnerId) {
		var claimedAt = winners.claim(winnerId, userId);
		if (claimedAt.isPresent()) {
			return new ClaimedWin(winnerId, CLAIMED, claimedAt.get());
		}
		var state = winners.findClaimState(winnerId, userId).orElseThrow(GiveawayErrors::notFound);
		if (CLAIMED.equals(state.status())) {
			return new ClaimedWin(winnerId, CLAIMED, state.claimedAt());
		}
		throw GiveawayErrors.invalidState("쿠폰이 지급된 뒤 수령을 확인할 수 있습니다.");
	}

	private S3Service storage() {
		var storage = couponImages.getIfAvailable();
		if (storage == null) {
			throw new IllegalStateException("쿠폰 이미지 저장소가 설정되지 않았습니다.");
		}
		return storage;
	}

	public record OpenedCoupon(URI imageUrl, Instant expiresAt) {
	}

	public record ClaimedWin(long winnerId, String status, Instant claimedAt) {
	}
}
