package com.team12.platform.notify.push;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import com.team12.platform.notify.repository.PushSubscriptionRepository;

@ActiveProfiles("push")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
	"qkok.push.poll-interval=1h",
	"qkok.push.allowed-endpoint-hosts=127.0.0.1",
	// RFC 8291 예시 키를 테스트용 VAPID 키로 쓴다
	"qkok.push.vapid-public-key=BP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIg"
		+ "Dll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8",
	"qkok.push.vapid-private-key=yfWPiYE-n46HLnH0KqZOF1fJJU3MYrct3AELtAQ-oRw"})
class PushWorkerIntegrationTest {
	private static final String UA_PUBLIC = "BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcx"
		+ "aOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4";
	private static final String AUTH = "BTBZMqHH6r4Tts7J_aSIgg";
	private static final Map<String, Headers> RECEIVED = new ConcurrentHashMap<>();
	private static HttpServer server;

	@Autowired
	private JdbcTemplate database;

	@Autowired
	private PushWorker worker;

	@Autowired
	private PushSubscriptionRepository subscriptions;

	@BeforeAll
	static void startPushService(
		@Autowired
		DataSource dataSource) throws Exception {
		// Worker 역할은 Flyway를 실행하지 않으므로 테스트가 직접 최신 스키마를 맞춘다
		Flyway.configure().dataSource(dataSource).load().migrate();
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", exchange -> {
			String path = exchange.getRequestURI().getPath();
			RECEIVED.put(path, exchange.getRequestHeaders());
			exchange.getRequestBody().readAllBytes();
			int status = path.startsWith("/ok") ? 201 : path.startsWith("/gone") ? 410 : 500;
			exchange.sendResponseHeaders(status, -1);
			exchange.close();
		});
		server.start();
	}

	@AfterAll
	static void stopPushService() {
		server.stop(0);
	}

	@Test
	@DisplayName("푸시 서비스가 수락하면 SENT가 되고 암호화 헤더와 VAPID 인증을 보낸다")
	void marksSentWhenAccepted() {
		String path = "/ok/" + UUID.randomUUID();
		long notification = pendingNotificationFor(path);

		sendUntilClaimed(notification);

		assertThat(pushStatus(notification)).isEqualTo("SENT");
		Headers headers = RECEIVED.get(path);
		assertThat(headers.getFirst("Content-Encoding")).isEqualTo("aes128gcm");
		assertThat(headers.getFirst("Authorization")).startsWith("vapid t=");
		assertThat(database.queryForObject(
			"SELECT last_success_at IS NOT NULL FROM push_subscriptions WHERE endpoint = ?", Boolean.class,
			endpoint(path))).isTrue();
	}

	@Test
	@DisplayName("410이면 구독을 지우고 SKIPPED로 끝낸다")
	void deletesGoneSubscription() {
		String path = "/gone/" + UUID.randomUUID();
		long notification = pendingNotificationFor(path);

		sendUntilClaimed(notification);

		assertThat(pushStatus(notification)).isEqualTo("SKIPPED");
		assertThat(database.queryForObject("SELECT count(*) FROM push_subscriptions WHERE endpoint = ?",
			Integer.class, endpoint(path))).isZero();
	}

	@Test
	@DisplayName("허용하지 않은 주소의 구독으로는 보내지 않고 지운 뒤 SKIPPED로 끝낸다")
	void neverSendsToUnlistedEndpoint() {
		long notification = pendingNotificationFor("/ok/" + UUID.randomUUID());
		long userId = database.queryForObject("SELECT user_id FROM notifications WHERE id = ?", Long.class,
			notification);
		database.update("UPDATE push_subscriptions SET endpoint = ? WHERE user_id = ?",
			"http://localhost:" + server.getAddress().getPort() + "/ok/internal", userId);

		sendUntilClaimed(notification);

		assertThat(pushStatus(notification)).isEqualTo("SKIPPED");
		assertThat(RECEIVED).doesNotContainKey("/ok/internal");
		assertThat(database.queryForObject("SELECT count(*) FROM push_subscriptions WHERE user_id = ?",
			Integer.class, userId)).isZero();
	}

	@Test
	@DisplayName("일시 실패면 PENDING으로 남기고 나중에 다시 보낸다")
	void retriesTemporaryFailure() {
		String path = "/error/" + UUID.randomUUID();
		long notification = pendingNotificationFor(path);

		sendUntilClaimed(notification);

		assertThat(pushStatus(notification)).isEqualTo("PENDING");
		assertThat(database.queryForObject("""
			SELECT push_attempts = 1 AND due_at > now() AND push_claim_token IS NULL FROM notifications WHERE id = ?
			""", Boolean.class, notification)).isTrue();
	}

	@Test
	@DisplayName("같은 브라우저 구독을 다시 등록하면 한 행만 남고 마지막 사용자로 바뀐다")
	void upsertsByEndpoint() {
		String endpoint = endpoint("/ok/" + UUID.randomUUID());
		long first = user();
		long second = user();

		subscriptions.upsert(first, endpoint, UA_PUBLIC, AUTH);
		subscriptions.upsert(second, endpoint, UA_PUBLIC, AUTH);

		assertThat(database.queryForList("SELECT user_id FROM push_subscriptions WHERE endpoint = ?", Long.class,
			endpoint)).isEqualTo(List.of(second));
	}

	@Test
	@DisplayName("늦게 온 404/410은 그사이 다른 계정으로 다시 등록된 구독을 지우지 않는다")
	void keepsSubscriptionRenewedAfterSending() {
		String endpoint = endpoint("/gone/" + UUID.randomUUID());
		long previous = user();
		long next = user();
		subscriptions.upsert(previous, endpoint, UA_PUBLIC, AUTH);
		var sent = subscriptions.findByUser(previous).getFirst();
		subscriptions.upsert(next, endpoint, UA_PUBLIC, AUTH);

		subscriptions.deleteIfUnchanged(sent, previous);

		assertThat(subscriptions.findByUser(next)).hasSize(1);
	}

	private void sendUntilClaimed(long notification) {
		// 공유 DB에 다른 테스트가 남긴 대기 알림이 있을 수 있어 내 알림이 처리될 때까지 반복한다
		for (int i = 0; i < 20 && claimable(notification); i++) {
			worker.sendDue().join();
		}
	}

	private boolean claimable(long notification) {
		return database.queryForObject("""
			SELECT push_status = 'PENDING' AND push_attempts = 0 FROM notifications WHERE id = ?
			""", Boolean.class, notification);
	}

	private long pendingNotificationFor(String path) {
		long userId = user();
		long roomId = database.queryForObject("""
			INSERT INTO chat_rooms (host_id, title, join_code) VALUES (?, '행사', ?) RETURNING id
			""", Long.class, userId, UUID.randomUUID().toString().substring(0, 8));
		subscriptions.upsert(userId, endpoint(path), UA_PUBLIC, AUTH);
		return database.queryForObject("""
			INSERT INTO notifications (user_id, event_id, type, ref_id, payload, due_at, push_status)
			VALUES (?, ?, 'ANSWER_STARTED', 1, '{"eventId": 1, "representativeText": "질문"}'::jsonb, now(), 'PENDING')
			RETURNING id
			""", Long.class, userId, roomId);
	}

	private long user() {
		return database.queryForObject("""
			INSERT INTO users (provider, provider_subject, nickname) VALUES ('google', ?, '사용자') RETURNING id
			""", Long.class, "push-" + UUID.randomUUID());
	}

	private String pushStatus(long notification) {
		return database.queryForObject("SELECT push_status FROM notifications WHERE id = ?", String.class,
			notification);
	}

	private static String endpoint(String path) {
		return "http://127.0.0.1:" + server.getAddress().getPort() + path;
	}
}
