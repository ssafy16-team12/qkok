package com.team12.platform.giveaway.api;

import java.time.Instant;

import com.team12.platform.giveaway.repository.GiveawayWinnerRepository.WinSummary;

public record WinResponse(long winnerId, String eventTitle, String prizeName, int winRank, String status,
	Instant couponExpiresAt) {
	static WinResponse from(WinSummary win) {
		return new WinResponse(win.winnerId(), win.eventTitle(), win.prizeName(), win.winRank(), win.status(),
			win.couponExpiresAt());
	}
}
