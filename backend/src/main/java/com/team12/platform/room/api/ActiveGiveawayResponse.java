package com.team12.platform.room.api;

import java.time.OffsetDateTime;

import com.team12.platform.giveaway.service.ActiveGiveawayService.ActiveGiveaway;

record ActiveGiveawayResponse(long id, String type, String prizeName, int capacity, int effectiveCapacity,
	int winnerCount, String status, OffsetDateTime opensAt) {
	static ActiveGiveawayResponse from(ActiveGiveaway item) {
		return new ActiveGiveawayResponse(item.id(), item.type(), item.prizeName(), item.capacity(),
			item.effectiveCapacity(), item.winnerCount(), item.status(), item.opensAt());
	}
}
