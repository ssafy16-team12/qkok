package com.team12.platform.giveaway.api;

import java.time.Instant;
import java.util.List;

import com.team12.platform.giveaway.service.CouponService.CouponStock;

/**
 * @param availableCount 배정할 수 있는 재고(미배정이고 만료되지 않은 쿠폰 수)
 */
public record CouponStockResponse(int availableCount, List<Item> coupons) {
	static CouponStockResponse from(CouponStock stock) {
		return new CouponStockResponse(stock.availableCount(), stock.coupons().stream()
			.map(coupon -> new Item(coupon.couponId(), coupon.status(), coupon.assignedTo(), coupon.expiresAt()))
			.toList());
	}

	/**
	 * @param assignedTo 배정된 당첨자의 마스킹한 닉네임. 미배정이면 null
	 */
	public record Item(long couponId, String status, String assignedTo, Instant expiresAt) {
	}
}
