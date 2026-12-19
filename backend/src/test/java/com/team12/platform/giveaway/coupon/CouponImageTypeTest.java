package com.team12.platform.giveaway.coupon;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;

class CouponImageTypeTest {
	static final byte[] PNG = {(byte)0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0, 0};
	static final byte[] JPEG = {(byte)0xFF, (byte)0xD8, (byte)0xFF, (byte)0xE0, 0, 0};

	@Test
	void detectsPngAndJpegFromFileSignature() {
		assertThat(CouponImageType.detect(new ByteArrayResource(PNG))).contains(CouponImageType.PNG);
		assertThat(CouponImageType.detect(new ByteArrayResource(JPEG))).contains(CouponImageType.JPEG);
		assertThat(CouponImageType.PNG.contentType()).isEqualTo("image/png");
		assertThat(CouponImageType.JPEG.contentType()).isEqualTo("image/jpeg");
	}

	@Test
	void rejectsOtherOrTruncatedFiles() {
		assertThat(CouponImageType.detect(new ByteArrayResource("GIF89a..".getBytes(StandardCharsets.US_ASCII))))
			.isEmpty();
		assertThat(CouponImageType.detect(new ByteArrayResource(new byte[] {(byte)0x89, 'P'}))).isEmpty();
		assertThat(CouponImageType.detect(new ByteArrayResource(new byte[0]))).isEmpty();
	}
}
