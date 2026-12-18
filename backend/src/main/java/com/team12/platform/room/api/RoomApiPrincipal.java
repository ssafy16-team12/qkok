package com.team12.platform.room.api;

import java.security.Principal;
import java.util.OptionalLong;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class RoomApiPrincipal {
	static OptionalLong userId(Principal principal) {
		if (principal == null) {
			return OptionalLong.empty();
		}
		try {
			long userId = Long.parseLong(principal.getName());
			return userId > 0 ? OptionalLong.of(userId) : OptionalLong.empty();
		} catch (NumberFormatException exception) {
			return OptionalLong.empty();
		}
	}
}
