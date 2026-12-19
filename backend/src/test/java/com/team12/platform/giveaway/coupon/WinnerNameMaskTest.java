package com.team12.platform.giveaway.coupon;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class WinnerNameMaskTest {
	@ParameterizedTest
	@CsvSource({
		"개발자짱, 개발***",
		"abc, ab***",
		"민주, 민***",
		"a, a***",
		"😀😀😀, 😀😀***"
	})
	void showsSpecifiedLeadingCharactersOnly(String nickname, String expected) {
		assertThat(WinnerNameMask.mask(nickname)).isEqualTo(expected);
	}
}
