package com.team12.platform.question.classifier;

import java.text.Normalizer;
import java.util.regex.Pattern;

public final class QuestionTextMasker {
	private static final Pattern REPEATED_JAMO = Pattern
		.compile("([\\p{InHangul_Jamo}\\p{InHangul_Compatibility_Jamo}])\\1{2,}");
	private static final String EMAIL_ATOM = "[\\p{L}\\p{M}\\p{Nd}!#$%&'*+/=?^_`{|}~-]+";
	private static final String DOMAIN_LABEL = "[\\p{L}\\p{Nd}](?:[\\p{L}\\p{M}\\p{Nd}-]{0,61}[\\p{L}\\p{Nd}])?";
	private static final String TOP_LEVEL_DOMAIN = "(?:xn--[A-Za-z0-9-]{1,59}|[A-Za-z]{2,63})(?![A-Za-z0-9-])"
		+ "|[\\p{L}&&[^A-Za-z]][\\p{L}\\p{M}]{1,62}";
	private static final Pattern EMAIL = Pattern.compile(
		EMAIL_ATOM + "(?:\\." + EMAIL_ATOM + ")*@(?:" + DOMAIN_LABEL + "\\.)+(?:" + TOP_LEVEL_DOMAIN + ")");

	private static final String SEPARATOR = "[\\h.-]*";
	private static final String KOREAN_AREA_OR_SERVICE_CODE = "(?:2|[3-6][1-5]|1[016-9]|50[2-8]|[78]0)";
	private static final String DOMESTIC_PREFIX = "(?:0" + KOREAN_AREA_OR_SERVICE_CODE + "\\)?|\\(0"
		+ KOREAN_AREA_OR_SERVICE_CODE + "\\))";
	private static final String INTERNATIONAL_PREFIX = "\\+82" + SEPARATOR + "(?:\\(0\\)" + SEPARATOR + ")?(?:0?"
		+ KOREAN_AREA_OR_SERVICE_CODE + "|\\(0?"
		+ KOREAN_AREA_OR_SERVICE_CODE + "\\))";
	private static final Pattern PHONE = Pattern.compile(
		"(?<!\\p{Nd})(?:(?:" + INTERNATIONAL_PREFIX + "|" + DOMESTIC_PREFIX + ")" + SEPARATOR
			+ "\\p{Nd}{3,4}" + SEPARATOR + "\\p{Nd}{4}|1[568]\\p{Nd}{2}[\\h.-]+\\p{Nd}{4})(?!\\p{Nd})");
	private static final Pattern LONG_NUMBER = Pattern.compile("\\p{Nd}{6,}");

	/** 모델 입력에는 개인정보 종류만 남긴다. */
	String prepare(String text) {
		return mask(normalize(text)).strip();
	}

	// [전화번호] 같은 대체 문구가 질문 의도를 바꾸지 않도록 비교할 때만 공백으로 치환한다.
	String comparisonText(String text) {
		return redact(normalize(text), false).strip();
	}

	private static String normalize(String text) {
		String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC);
		String withoutLinks = QuestionRuleClassifier.removeUrls(normalized);
		return REPEATED_JAMO.matcher(withoutLinks).replaceAll("$1");
	}

	public String mask(String text) {
		return redact(text, true);
	}

	private static String redact(String text, boolean label) {
		// 이메일과 전화번호 안의 긴 숫자열이 먼저 가려지면 나머지 일부가 남을 수 있습니다.
		String maskedEmails = EMAIL.matcher(text).replaceAll(label ? "[이메일]" : " ");
		String maskedPhones = PHONE.matcher(maskedEmails).replaceAll(label ? "[전화번호]" : " ");
		return LONG_NUMBER.matcher(maskedPhones).replaceAll(label ? "[숫자]" : " ");
	}
}
