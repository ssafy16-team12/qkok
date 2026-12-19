package com.team12.platform.giveaway.selection;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.team12.platform.giveaway.repository.CouponAwardRepository;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * 당첨 즉시 쿠폰 지급(GIFT-04). 당첨 기록, 쿠폰 한 장 배정, 당첨·지급 알림을 호출자의 트랜잭션 하나로 확정한다.
 * 쿠폰을 배정하지 못하면 예외를 던져 호출자 트랜잭션 전체를 롤백하므로 쿠폰 없는 당첨은 남지 않는다.
 */
@Service
@Profile("persister")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class CouponAwardService {
	private final CouponAwardRepository awards;

	/**
	 * 호출자는 경품 행을 잠그고, 재고({@link CouponAwardRepository#countAvailable})로 당첨 수를 이미 제한했다.
	 *
	 * @return 당첨 ID
	 * @throws IllegalStateException 배정할 쿠폰이 없거나 배정이 경합으로 실패한 경우(트랜잭션 롤백)
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public long award(long roomId, long giveawayId, long userId, int rank) {
		long winnerId = awards.insertWinner(giveawayId, userId, rank);
		long couponId = awards.lockNextCoupon(giveawayId)
			.orElseThrow(() -> new IllegalStateException("당첨자에게 배정할 쿠폰이 없습니다."));
		if (awards.assignCoupon(couponId, giveawayId, winnerId) != 1) {
			throw new IllegalStateException("쿠폰 배정이 다른 작업과 겹쳤습니다.");
		}
		awards.insertNotification(userId, roomId, "WON", winnerId);
		awards.insertNotification(userId, roomId, "COUPON_ASSIGNED", couponId);
		return winnerId;
	}
}
