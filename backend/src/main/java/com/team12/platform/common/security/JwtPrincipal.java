package com.team12.platform.common.security;

import java.security.Principal;
import java.time.Instant;

public record JwtPrincipal(long userId, String tokenId, Instant expiresAt) implements Principal {
	@Override
	public String getName() {
		return Long.toString(userId);
	}
}
