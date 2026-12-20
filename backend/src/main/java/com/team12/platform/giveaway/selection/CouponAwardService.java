package com.team12.platform.giveaway.selection;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.team12.platform.giveaway.repository.CouponAwardRepository;
import com.team12.platform.persist.RetryableBatchException;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * 당첨 즉시 쿠폰 지급(GIFT-04). 당첨 기록, 쿠폰 한 장 배정, 당첨·지급 알림(Web Push 발송 대기)을 호출자의 트랜잭션 하나로
 * 확정한다.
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
	 * @throws RetryableBatchException 배정 시각에 유효한 쿠폰이 없거나(만료 경합) 배정이 다른 작업과 겹친 경우. 트랜잭션을 롤백하고
	 *     같은 묶음을 다시 판정하면 남은 재고 기준으로 풀린다(CHAT-11)
	 * @throws IllegalStateException 알림을 기록하지 못한 경우(데이터 결함)
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public long award(long roomId, long giveawayId, long userId, int rank) {
		long winnerId = awards.insertWinner(giveawayId, userId, rank);
		// 잠금 대기나 앞선 당첨자 처리 중에 만료된 쿠폰을 주지 않도록 실제 배정 시각으로 확인한다.
		var awardAt = awards.currentTime();
		long couponId = awards.lockNextCoupon(giveawayId, awardAt)
			.orElseThrow(() -> new RetryableBatchException("당첨자에게 배정할 유효한 쿠폰이 없습니다."));
		if (awards.assignCoupon(couponId, giveawayId, winnerId, awardAt) != 1) {
			throw new RetryableBatchException("쿠폰 배정이 다른 작업과 겹쳤습니다.");
		}
		if (awards.insertWinNotifications(roomId, giveawayId, userId, winnerId, rank, couponId) != 2) {
			throw new IllegalStateException("당첨·지급 알림을 기록하지 못했습니다.");
		}
		return winnerId;
	}
}
