package com.team12.platform.giveaway.coupon;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class CouponCodeTest {
	@Test
	void treatsSpacingHyphensCaseAndFullWidthAsSameCode() {
		var expected = CouponCode.hash("ABCD-1234-EFGH");

		assertThat(CouponCode.hash("abcd 1234 efgh")).isEqualTo(expected);
		assertThat(CouponCode.hash(" ＡＢＣＤ１２３４ＥＦＧＨ ")).isEqualTo(expected);
		assertThat(expected).hasValueSatisfying(hash -> assertThat(hash).hasSize(64).matches("[0-9a-f]{64}"));
	}

	@Test
	void distinguishesDifferentCodes() {
		assertThat(CouponCode.hash("ABCD-1234")).isNotEqualTo(CouponCode.hash("ABCD-1235"));
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = {"", "   ", "A-B-C", "- - -"})
	void rejectsCodesShorterThanFourCharacters(String raw) {
		assertThat(CouponCode.hash(raw)).isEmpty();
	}

	@Test
	void acceptsUpToOneHundredCharacters() {
		assertThat(CouponCode.hash("A".repeat(CouponCode.MAX_LENGTH))).isPresent();
		assertThat(CouponCode.hash("A".repeat(CouponCode.MAX_LENGTH + 1))).isEmpty();
	}
}
