package com.team12.platform.giveaway.coupon;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Arrays;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

import org.springframework.core.io.InputStreamSource;

/**
 * 쿠폰 이미지는 PNG와 JPEG만 받는다. 클라이언트가 보낸 Content-Type은 믿지 않고 파일 앞부분의 서명으로 판별한 뒤,
 * 당첨자가 실제로 열 수 있도록 끝까지 디코딩해 본다.
 */
public enum CouponImageType {
	PNG("image/png", "png", new byte[] {(byte)0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'}),
	JPEG("image/jpeg", "jpeg", new byte[] {(byte)0xFF, (byte)0xD8, (byte)0xFF});

	static final int MAX_SIDE = 10_000;
	static final long MAX_PIXELS = 40_000_000L;
	/** 디코딩할 때 메모리에 올리는 화소 수 상한. 큰 이미지는 축소 샘플링으로 읽는다. */
	static final long DECODED_PIXELS = 1_000_000L;
	private static final int HEADER_LENGTH = 8;

	private final String contentType;
	private final String formatName;
	private final byte[] signature;

	CouponImageType(String contentType, String formatName, byte[] signature) {
		this.contentType = contentType;
		this.formatName = formatName;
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

	/**
	 * 이미지 데이터를 끝까지 디코딩할 수 있는지 확인한다. 가로·세로 {@value #MAX_SIDE}px, 전체 {@value #MAX_PIXELS}화소를
	 * 넘으면 거절한다. 잘린 JPEG는 예외 대신 경고만 내므로 경고도 실패로 본다.
	 */
	public boolean canDecode(InputStreamSource image) {
		var readers = ImageIO.getImageReadersByFormatName(formatName);
		if (!readers.hasNext()) {
			return false;
		}
		var reader = readers.next();
		try (InputStream input = image.getInputStream();
			var stream = new MemoryCacheImageInputStream(input)) {
			reader.setInput(stream, true, true);
			int width = reader.getWidth(0);
			int height = reader.getHeight(0);
			long pixels = (long)width * height;
			if (width <= 0 || height <= 0 || width > MAX_SIDE || height > MAX_SIDE || pixels > MAX_PIXELS) {
				return false;
			}
			var warned = new AtomicBoolean();
			reader.addIIOReadWarningListener((source, warning) -> warned.set(true));
			var param = reader.getDefaultReadParam();
			int step = (int)Math.max(1, Math.ceil(Math.sqrt((double)pixels / DECODED_PIXELS)));
			param.setSourceSubsampling(step, step, 0, 0);
			reader.read(0, param);
			return !warned.get();
		} catch (IOException | RuntimeException ex) {
			return false;
		} finally {
			reader.dispose();
		}
	}

	private static boolean startsWith(byte[] header, byte[] signature) {
		return header.length >= signature.length
			&& Arrays.equals(header, 0, signature.length, signature, 0, signature.length);
	}
}
