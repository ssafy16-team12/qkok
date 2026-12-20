package com.team12.platform.giveaway.api;

import java.time.OffsetDateTime;

import com.team12.platform.giveaway.service.GiveawayService.GiveawayCardView;

/**
 * @param effectiveCapacity 확정된 당첨 상한. 확정 전에는 null
 * @param availableCoupons 배정할 수 있는 쿠폰 수. 호스트에게만 제공하고 참여자에게는 null
 * @param opensAt 선착순 실제 시작 시각. 호스트에게만 제공하고 참여자에게는 null
 */
public record GiveawayCardResponse(long id, String type, String prizeName, int capacity, Integer effectiveCapacity,
	int winnerCount, String status, Integer availableCoupons, OffsetDateTime opensAt) {
	static GiveawayCardResponse from(GiveawayCardView card) {
		return new GiveawayCardResponse(card.id(), card.type(), card.prizeName(), card.capacity(),
			card.effectiveCapacity(), card.winnerCount(), card.status(), card.availableCoupons(), card.opensAt());
	}
}
