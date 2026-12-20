package com.team12.platform.giveaway.api;

import java.security.Principal;

import com.team12.platform.giveaway.service.GiveawayErrors;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class GiveawayApiPrincipal {
	/**
	 * 인증 필터가 채운 주체 이름(사용자 ID)을 읽는다. 없거나 숫자가 아니면 미인증으로 본다.
	 */
	static long userId(Principal principal) {
		if (principal != null) {
			try {
				long userId = Long.parseLong(principal.getName());
				if (userId > 0) {
					return userId;
				}
			} catch (NumberFormatException ignored) {
				// 숫자가 아닌 주체는 인증되지 않은 요청으로 처리한다.
			}
		}
		throw GiveawayErrors.unauthenticated();
	}
}
