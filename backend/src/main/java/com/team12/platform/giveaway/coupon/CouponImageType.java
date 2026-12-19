package com.team12.platform.giveaway.coupon;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Arrays;
import java.util.Optional;

import org.springframework.core.io.InputStreamSource;

/**
 * 쿠폰 이미지는 PNG와 JPEG만 받는다. 클라이언트가 보낸 Content-Type은 믿지 않고 파일 앞부분의 서명으로 판별한다.
 */
public enum CouponImageType {
	PNG("image/png", new byte[] {(byte)0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'}),
	JPEG("image/jpeg", new byte[] {(byte)0xFF, (byte)0xD8, (byte)0xFF});

	private static final int HEADER_LENGTH = 8;

	private final String contentType;
	private final byte[] signature;

	CouponImageType(String contentType, byte[] signature) {
		this.contentType = contentType;
		this.signature = signature;
	}

	public String contentType() {
		return contentType;
	}

	public static Optional<CouponImageType> detect(InputStreamSource image) {
		byte[] header;
		try (InputStream input = image.getInputStream()) {
			header = input.readNBytes(HEADER_LENGTH);
		} catch (IOException ex) {
			throw new UncheckedIOException("쿠폰 이미지를 읽을 수 없습니다.", ex);
		}
		return Arrays.stream(values())
			.filter(type -> startsWith(header, type.signature))
			.findFirst();
	}

	private static boolean startsWith(byte[] header, byte[] signature) {
		return header.length >= signature.length
			&& Arrays.equals(header, 0, signature.length, signature, 0, signature.length);
	}
}
