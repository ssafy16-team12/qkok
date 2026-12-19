package com.team12.platform.giveaway.coupon;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.UUID;

import org.springframework.core.io.InputStreamSource;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.ContentStreamProvider;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * 쿠폰 이미지를 비공개 버킷에 보관한다. 객체 URL은 공개하지 않고 짧은 만료의 서명 URL로만 내려준다.
 * 호출자는 업로드·삭제·URL 발급 전에 호스트 또는 당첨자 본인 권한을 확인해야 한다.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class S3Service {
	private final S3Client client;
	private final S3Presigner presigner;
	private final String bucket;
	private final Duration presignTtl;

	/**
	 * SDK가 재시도할 때마다 본문을 처음부터 다시 열 수 있도록 {@link InputStreamSource}를 받는다.
	 * 다시 열기 전에 이전 스트림을 닫는다.
	 * {@code MultipartFile}을 그대로 넘길 수 있다.
	 *
	 * @return 새로 발급한 객체 키(UUID)
	 */
	public String upload(InputStreamSource content, long size, String contentType) {
		String key = UUID.randomUUID().toString();
		upload(key, content, size, contentType);
		return key;
	}

	/**
	 * 호출자가 정한 키로 올린다. 업로드 전에 키를 삭제 예정 목록에 남겨 두어 실패한 업로드도 정리할 수 있게 한다.
	 */
	public void upload(String key, InputStreamSource content, long size, String contentType) {
		client.putObject(request -> request.bucket(bucket).key(key).contentType(contentType).contentLength(size),
			RequestBody.fromContentProvider(ContentStreamProvider.fromInputStreamSupplier(() -> open(content)), size,
				contentType));
	}

	public void delete(String key) {
		client.deleteObject(request -> request.bucket(bucket).key(key));
	}

	public URI presignedUrl(String key) {
		var presigned = presigner.presignGetObject(request -> request
			.signatureDuration(presignTtl)
			.getObjectRequest(get -> get.bucket(bucket).key(key)));
		try {
			return presigned.url().toURI();
		} catch (URISyntaxException ex) {
			throw new IllegalStateException("쿠폰 이미지 서명 URL을 만들 수 없습니다.", ex);
		}
	}

	private static InputStream open(InputStreamSource content) {
		try {
			return content.getInputStream();
		} catch (IOException ex) {
			throw new UncheckedIOException("쿠폰 이미지를 읽을 수 없습니다.", ex);
		}
	}

	void createBucketIfMissing() {
		try {
			client.headBucket(request -> request.bucket(bucket));
		} catch (NoSuchBucketException ex) {
			client.createBucket(request -> request.bucket(bucket));
		}
	}
}
