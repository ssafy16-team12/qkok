package com.team12.platform.giveaway.api;

import java.util.List;

import com.team12.platform.giveaway.service.CouponService.RegisteredCoupons;

public record RegisterCouponsResponse(List<Created> created, List<Duplicate> duplicates) {
	static RegisterCouponsResponse from(RegisteredCoupons registered) {
		return new RegisterCouponsResponse(registered.createdIds().stream().map(Created::new).toList(),
			registered.duplicateFileNames().stream().map(Duplicate::new).toList());
	}

	public record Created(long couponId) {
	}

	public record Duplicate(String fileName) {
	}
}
