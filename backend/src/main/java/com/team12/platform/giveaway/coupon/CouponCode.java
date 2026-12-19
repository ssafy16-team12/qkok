package com.team12.platform.giveaway.coupon;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 호스트가 직접 입력한 쿠폰 코드를 중복 비교용 해시로 바꾼다. 원문은 저장하지 않는다.
 * 같은 쿠폰을 띄어쓰기·하이픈·대소문자만 다르게 입력해도 같은 코드로 본다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class CouponCode {
	static final int MIN_LENGTH = 4;
	static final int MAX_LENGTH = 100;
	private static final Pattern SEPARATORS = Pattern.compile("[\\s\\-]+");

	/**
	 * @return 정규화한 코드의 SHA-256 16진수(64자). 정규화 뒤 길이가 4~100자가 아니면 비어 있다.
	 */
	public static Optional<String> hash(String raw) {
		if (raw == null) {
			return Optional.empty();
		}
		String normalized = SEPARATORS.matcher(Normalizer.normalize(raw, Normalizer.Form.NFKC))
			.replaceAll("")
			.toUpperCase(Locale.ROOT);
		int length = normalized.codePointCount(0, normalized.length());
		if (length < MIN_LENGTH || length > MAX_LENGTH) {
			return Optional.empty();
		}
		return Optional.of(HexFormat.of().formatHex(sha256(normalized)));
	}

	private static byte[] sha256(String value) {
		try {
			return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
		} catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("SHA-256을 사용할 수 없습니다.", ex);
		}
	}
}
