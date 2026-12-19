package com.team12.platform.giveaway.coupon;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;

class CouponImageTypeTest {
	@Test
	void detectsPngAndJpegFromFileSignature() {
		assertThat(CouponImageType.detect(resource(TestImages.png()))).contains(CouponImageType.PNG);
		assertThat(CouponImageType.detect(resource(TestImages.jpeg()))).contains(CouponImageType.JPEG);
		assertThat(CouponImageType.PNG.contentType()).isEqualTo("image/png");
		assertThat(CouponImageType.JPEG.contentType()).isEqualTo("image/jpeg");
	}

	@Test
	void rejectsOtherOrTooShortFiles() {
		assertThat(CouponImageType.detect(resource("GIF89a..".getBytes(StandardCharsets.US_ASCII)))).isEmpty();
		assertThat(CouponImageType.detect(resource(new byte[] {(byte)0x89, 'P'}))).isEmpty();
		assertThat(CouponImageType.detect(resource(new byte[0]))).isEmpty();
	}

	@Test
	void decodesCompleteImages() {
		assertThat(CouponImageType.PNG.canDecode(resource(TestImages.png()))).isTrue();
		assertThat(CouponImageType.JPEG.canDecode(resource(TestImages.jpeg()))).isTrue();
	}

	@Test
	void rejectsTruncatedImagesWhoseHeaderStillMatches() {
		byte[] png = TestImages.truncated(TestImages.png());
		byte[] jpeg = TestImages.truncated(TestImages.jpeg());

		assertThat(CouponImageType.detect(resource(png))).contains(CouponImageType.PNG);
		assertThat(CouponImageType.PNG.canDecode(resource(png))).isFalse();
		assertThat(CouponImageType.detect(resource(jpeg))).contains(CouponImageType.JPEG);
		assertThat(CouponImageType.JPEG.canDecode(resource(jpeg))).isFalse();
	}

	@Test
	void rejectsImagesOverThePixelLimitBeforeDecoding() {
		byte[] tooWide = TestImages.encode("png", CouponImageType.MAX_SIDE + 1, 1);

		assertThat(CouponImageType.PNG.canDecode(resource(tooWide))).isFalse();
	}

	@Test
	void decodesLargeImagesWithSubsampling() {
		byte[] large = TestImages.encode("png", 3000, 2000);

		assertThat(CouponImageType.PNG.canDecode(resource(large))).isTrue();
	}

	private static ByteArrayResource resource(byte[] bytes) {
		return new ByteArrayResource(bytes);
	}
}
