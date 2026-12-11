package com.team12.platform.giveaway.coupon;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.test.context.support.TestPropertySourceUtils;

import software.amazon.awssdk.services.s3.S3Client;

@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
class S3ServiceTest {
	private static final String ENDPOINT = "http://127.0.0.1:"
		+ Objects.requireNonNullElse(System.getenv("MINIO_HOST_PORT"), "9000");
	private static final String BUCKET = "coupon-test-" + UUID.randomUUID();
	private static final byte[] IMAGE = "png-bytes".getBytes(StandardCharsets.UTF_8);

	private static final HttpClient HTTP = HttpClient.newHttpClient();

	private static AnnotationConfigApplicationContext context;
	private static S3Service storage;

	@BeforeAll
	static void startStorage() {
		context = new AnnotationConfigApplicationContext();
		context.getEnvironment().setActiveProfiles("api");
		TestPropertySourceUtils.addInlinedPropertiesToEnvironment(context,
			"qkok.coupon-storage.enabled=true",
			"qkok.coupon-storage.bucket=" + BUCKET,
			"qkok.coupon-storage.region=us-east-1",
			"qkok.coupon-storage.endpoint=" + ENDPOINT,
			"qkok.coupon-storage.access-key=" + System.getenv("MINIO_ROOT_USER"),
			"qkok.coupon-storage.secret-key=" + System.getenv("MINIO_ROOT_PASSWORD"),
			"qkok.coupon-storage.create-bucket=true");
		context.register(S3Config.class);
		context.refresh();
		storage = context.getBean(S3Service.class);
	}

	@AfterAll
	static void removeBucket() {
		if (context == null) {
			return;
		}
		var client = context.getBean(S3Client.class);
		client.listObjectsV2Paginator(request -> request.bucket(BUCKET)).contents()
			.forEach(object -> client.deleteObject(request -> request.bucket(BUCKET).key(object.key())));
		client.deleteBucket(request -> request.bucket(BUCKET));
		context.close();
	}

	@Test
	void uploadedImageIsReadableThroughPresignedUrl() throws Exception {
		String key = upload();

		HttpResponse<byte[]> response = get(storage.presignedUrl(key));

		assertThat(response.statusCode()).isEqualTo(200);
		assertThat(response.body()).isEqualTo(IMAGE);
	}

	@Test
	void directObjectUrlIsRejected() throws Exception {
		String key = upload();

		HttpResponse<byte[]> response = get(URI.create(ENDPOINT + "/" + BUCKET + "/" + key));

		assertThat(response.statusCode()).isEqualTo(403);
	}

	@Test
	void presignedUrlExpiresAfterSixtySeconds() {
		URI url = storage.presignedUrl(upload());

		assertThat(url.getQuery()).contains("X-Amz-Expires=60").contains("X-Amz-SignedHeaders=host");
	}

	@Test
	void deletedImageIsNoLongerAvailable() throws Exception {
		String key = upload();
		URI url = storage.presignedUrl(key);

		storage.delete(key);

		assertThat(get(url).statusCode()).isEqualTo(404);
	}

	@Test
	void eachUploadGetsNewUuidKey() {
		String first = upload();
		String second = upload();

		assertThat(UUID.fromString(first)).isNotEqualTo(UUID.fromString(second));
	}

	private static String upload() {
		return storage.upload(new ByteArrayResource(IMAGE), IMAGE.length, "image/png");
	}

	private static HttpResponse<byte[]> get(URI url) throws IOException, InterruptedException {
		return HTTP.send(HttpRequest.newBuilder(url).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
	}
}
