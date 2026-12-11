package com.team12.platform.giveaway.coupon;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.InputStreamSource;

import com.sun.net.httpserver.HttpServer;

import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

class S3ServiceRetryTest {
	private static final String BUCKET = "coupon-images";

	private final List<String> putPaths = new CopyOnWriteArrayList<>();
	private final List<Integer> putBodySizes = new CopyOnWriteArrayList<>();
	private final AtomicInteger putCount = new AtomicInteger();

	private HttpServer server;
	private S3Client client;
	private S3Presigner presigner;

	@BeforeEach
	void startServer() throws IOException {
		// 첫 PUT에는 503, 다음 PUT에는 성공을 돌려주는 S3 모의 서버
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", exchange -> {
			byte[] body = exchange.getRequestBody().readAllBytes();
			if ("PUT".equals(exchange.getRequestMethod())) {
				putPaths.add(exchange.getRequestURI().getPath());
				putBodySizes.add(body.length);
				if (putCount.incrementAndGet() == 1) {
					exchange.sendResponseHeaders(503, -1);
					exchange.close();
					return;
				}
			}
			exchange.getResponseHeaders().add("ETag", "\"etag\"");
			exchange.sendResponseHeaders(200, -1);
			exchange.close();
		});
		server.start();

		URI endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
		var credentials = StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test-secret"));
		client = S3Client.builder()
			.region(Region.US_EAST_1)
			.credentialsProvider(credentials)
			.endpointOverride(endpoint)
			.forcePathStyle(true)
			.build();
		presigner = S3Presigner.builder()
			.region(Region.US_EAST_1)
			.credentialsProvider(credentials)
			.endpointOverride(endpoint)
			.build();
	}

	@AfterEach
	void stopServer() {
		client.close();
		presigner.close();
		server.stop(0);
	}

	@Test
	void fileUploadIsRetriedWithSameKeyAfterServiceUnavailable(
		@TempDir
		Path directory) throws IOException {
		byte[] image = new byte[256 * 1024];
		Path file = Files.write(directory.resolve("coupon.png"), image);
		var storage = new S3Service(client, presigner, BUCKET, Duration.ofSeconds(60));

		String key = storage.upload(new FileSystemResource(file), image.length, "image/png");

		assertThat(putCount.get()).isEqualTo(2);
		assertThat(putPaths).containsExactly("/" + BUCKET + "/" + key, "/" + BUCKET + "/" + key);
		assertThat(putBodySizes.get(1)).isGreaterThanOrEqualTo(image.length);
	}

	@Test
	void previousStreamIsClosedBeforeRetryOpensAnother() {
		byte[] image = new byte[256 * 1024];
		List<TrackedStream> opened = new CopyOnWriteArrayList<>();
		InputStreamSource source = () -> {
			var stream = new TrackedStream(image);
			opened.add(stream);
			return stream;
		};
		var storage = new S3Service(client, presigner, BUCKET, Duration.ofSeconds(60));

		storage.upload(source, image.length, "image/png");

		assertThat(putCount.get()).isEqualTo(2);
		assertThat(opened).hasSizeGreaterThanOrEqualTo(2).allMatch(TrackedStream::isClosed);
	}

	private static final class TrackedStream extends ByteArrayInputStream {
		private volatile boolean closed;

		TrackedStream(byte[] content) {
			super(content);
		}

		@Override
		public void close() throws IOException {
			closed = true;
			super.close();
		}

		boolean isClosed() {
			return closed;
		}
	}
}
