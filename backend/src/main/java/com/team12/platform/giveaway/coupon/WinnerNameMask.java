package com.team12.platform.giveaway.coupon;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * SPEC 3.3의 당첨자 표시 규칙: 닉네임 앞 2글자 + {@code ***}, 2글자 이하이면 첫 글자 + {@code ***}.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class WinnerNameMask {
	private static final String MASK = "***";

	public static String mask(String nickname) {
		if (nickname == null || nickname.isEmpty()) {
			return MASK;
		}
		int length = nickname.codePointCount(0, nickname.length());
		int visible = length <= 2 ? 1 : 2;
		return nickname.substring(0, nickname.offsetByCodePoints(0, visible)) + MASK;
	}
}
