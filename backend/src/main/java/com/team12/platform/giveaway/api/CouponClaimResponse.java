package com.team12.platform.giveaway.api;

import java.time.Instant;

public record CouponClaimResponse(long winnerId, String status, Instant claimedAt) {
}
