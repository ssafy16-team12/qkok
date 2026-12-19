package com.team12.platform.giveaway.coupon;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Arrays;

import javax.imageio.ImageIO;

/**
 * 테스트용으로 실제 디코딩 가능한 쿠폰 이미지를 만든다.
 */
public final class TestImages {
	private TestImages() {
		throw new AssertionError("인스턴스를 만들지 않는다.");
	}

	public static byte[] png() {
		return encode("png", 64, 32);
	}

	public static byte[] jpeg() {
		return encode("jpeg", 64, 32);
	}

	/**
	 * 헤더는 그대로 두고 데이터 뒷부분을 잘라 열 수 없게 만든 이미지
	 */
	public static byte[] truncated(byte[] image) {
		return Arrays.copyOf(image, image.length / 2);
	}

	static byte[] encode(String format, int width, int height) {
		var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
		var graphics = image.createGraphics();
		graphics.setColor(Color.ORANGE);
		graphics.fillRect(0, 0, width, height);
		graphics.setColor(Color.BLUE);
		graphics.drawString("QKOK", 4, height - 8);
		graphics.dispose();
		var out = new ByteArrayOutputStream();
		try {
			ImageIO.write(image, format, out);
		} catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		return out.toByteArray();
	}
}
