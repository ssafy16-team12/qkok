package com.team12.platform.giveaway.coupon;

import java.net.URI;
import java.time.Duration;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

@Configuration(proxyBeanMethods = false)
// API는 업로드·서명 URL, persister Worker는 보관 기한이 지난 이미지 정리(OPS-08)에 쓴다.
@Profile({"api", "persister"})
@ConditionalOnProperty(prefix = "qkok.coupon-storage", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(S3Config.Settings.class)
class S3Config {
	@Bean(destroyMethod = "close")
	S3Client couponImageS3Client(Settings settings) {
		var builder = S3Client.builder()
			.region(Region.of(settings.region()))
			.credentialsProvider(credentials(settings));
		if (settings.hasEndpoint()) {
			builder.endpointOverride(URI.create(settings.endpoint())).forcePathStyle(true);
		}
		return builder.build();
	}

	@Bean(destroyMethod = "close")
	S3Presigner couponImageS3Presigner(Settings settings) {
		var builder = S3Presigner.builder()
			.region(Region.of(settings.region()))
			.credentialsProvider(credentials(settings));
		if (settings.hasEndpoint()) {
			builder.endpointOverride(URI.create(settings.endpoint()))
				.serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build());
		}
		return builder.build();
	}

	@Bean
	S3Service s3Service(S3Client couponImageS3Client, S3Presigner couponImageS3Presigner,
		Settings settings) {
		var storage = new S3Service(couponImageS3Client, couponImageS3Presigner, settings.bucket(),
			settings.presignTtl());
		if (settings.createBucket()) {
			storage.createBucketIfMissing();
		}
		return storage;
	}

	// 운영은 IAM 역할(기본 자격 증명 체인)을 쓰고, 접근 키는 로컬 MinIO에서만 설정한다.
	private static AwsCredentialsProvider credentials(Settings settings) {
		if (StringUtils.hasText(settings.accessKey())) {
			return StaticCredentialsProvider.create(
				AwsBasicCredentials.create(settings.accessKey(), settings.secretKey()));
		}
		return DefaultCredentialsProvider.builder().build();
	}

	@ConfigurationProperties("qkok.coupon-storage")
	record Settings(
		String bucket,
		String region,
		String endpoint,
		String accessKey,
		String secretKey,
		@DefaultValue("60s") Duration presignTtl,
		@DefaultValue("false") boolean createBucket) {
		Settings {
			Assert.hasText(bucket, "쿠폰 이미지 버킷 이름이 필요합니다.");
			Assert.hasText(region, "쿠폰 이미지 저장소 리전이 필요합니다.");
			Assert.isTrue(StringUtils.hasText(accessKey) == StringUtils.hasText(secretKey),
				"쿠폰 이미지 저장소 접근 키와 비밀 키는 함께 설정해야 합니다.");
			Assert.isTrue(
				presignTtl != null && presignTtl.isPositive() && presignTtl.compareTo(Duration.ofDays(7)) <= 0,
				"쿠폰 이미지 서명 URL 만료 시간은 0초보다 길고 7일 이하여야 합니다.");
		}

		boolean hasEndpoint() {
			return StringUtils.hasText(endpoint);
		}
	}
}
