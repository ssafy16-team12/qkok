package com.team12.platform.question.classifier;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class QuestionTextMaskerTest {
	private final QuestionTextMasker masker = new QuestionTextMasker();

	@ParameterizedTest
	@ValueSource(strings = {
		"010-0000-0000", "01000000000", "010 0000 0000", "031.000.0000", "(02) 000-0000",
		"02)123-4567", "010)1234-5678", "031) 000-0000",
		"+82-10-0000-0000", "+82 (0)10 0000 0000", "1588-0000"
	})
	void masksTheEntirePhoneNumber(String phone) {
		assertThat(masker.mask("전화 " + phone + "입니다.")).isEqualTo("전화 [전화번호]입니다.");
	}

	@ParameterizedTest
	@ValueSource(strings = {
		"guest@example.test", "guest.123456+tag@sub.example.test", "guest@xn--9t4b11d.example",
		"사용자@예시.한국"
	})
	void masksTheEntireEmailAddress(String email) {
		assertThat(masker.mask("이메일 (" + email + ")로 보내주세요."))
			.isEqualTo("이메일 ([이메일])로 보내주세요.");
	}

	@Test
	void preservesKoreanTextImmediatelyAfterAnEmail() {
		assertThat(masker.mask("guest@example.test로 보내주세요.")).isEqualTo("[이메일]로 보내주세요.");
	}

	@Test
	void masksSixOrMoreConsecutiveDigitsIncludingUnicodeDigits() {
		assertThat(masker.mask("1부 12345 A123456B / 9876543 / １２３４５６ / ١٢٣٤٥٦"))
			.isEqualTo("1부 12345 A[숫자]B / [숫자] / [숫자] / [숫자]");
	}

	@Test
	void masksMultipleValuesAndIsStableWhenAppliedAgain() {
		String masked = masker.mask("  guest123456@example.test, 010-0000-0000 / 123456은 코멘트예요.  ");

		assertThat(masked).isEqualTo("  [이메일], [전화번호] / [숫자]은 코멘트예요.  ");
		assertThat(masker.mask(masked)).isEqualTo(masked);
	}

	@ParameterizedTest
	@ValueSource(strings = {"", "  ", "2번 질문입니다. 12:30에 시작하나요?", "여기는 12-34이고 12345는 그대로 둡니다."})
	void preservesTextWithoutPersonalInformation(String text) {
		assertThat(masker.mask(text)).isEqualTo(text);
	}
}
