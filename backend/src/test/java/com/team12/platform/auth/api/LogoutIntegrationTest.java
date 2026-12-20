package com.team12.platform.auth.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.web.MockCookie;

import com.nimbusds.jwt.SignedJWT;
import com.team12.platform.PlatformApplication;
import com.team12.platform.chat.ws.TestJwt;
import com.team12.platform.common.security.CsrfCookie;
import com.team12.platform.common.security.JwtChatConnections;
import com.team12.platform.common.security.JwtCookieAuthenticator;
import com.team12.platform.common.security.JwtPrincipal;
import com.team12.platform.common.security.ServiceJwtIssuer;

@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
class LogoutIntegrationTest {
	private static final String ORIGIN = "https://qkok.example";
	private final TestJwt keys = TestJwt.create();

	@Test
	void logoutClosesOnlyMatchingTabsAcrossTwoServers(
		@TempDir
		Path directory) throws Exception {
		try (var api = start("api", directory);
			var chat1 = start("chat", directory);
			var chat2 = start("chat", directory);
			var http = HttpClient.newHttpClient()) {
			var issuer = api.getBean(ServiceJwtIssuer.class);
			var redis = api.getBean(StringRedisTemplate.class);
			var cookie = issuer.issueCookie(42);
			String access = cookie.getName() + "=" + cookie.getValue();
			String other = cookie.getName() + "=" + issuer.issueCookie(42).getValue();
			String tokenId = SignedJWT.parse(cookie.getValue()).getJWTClaimsSet().getJWTID();
			String revoked = "auth:jwt:revoked:" + tokenId;
			String sessions = "auth:jwt:connections:" + tokenId;
			var csrf = MockCookie.parse(getCsrf(http, api, access).headers().firstValue("Set-Cookie").orElseThrow());
			var otherCsrf = MockCookie
				.parse(getCsrf(http, api, other).headers().firstValue("Set-Cookie").orElseThrow());
			try (var a = connect(http, chat1, access, csrf);
				var b = connect(http, chat1, access, csrf);
				var c = connect(http, chat2, access, csrf);
				var separateLogin = connect(http, chat2, other, otherCsrf)) {
				assertThat(redis.opsForSet().size(sessions)).isEqualTo(3);
				assertThat(logout(http, api, access, null).statusCode()).isEqualTo(403);
				assertThat(redis.hasKey(revoked)).isFalse();

				var result = logout(http, api, access, csrf);
				assertThat(result.statusCode()).isEqualTo(204);
				assertThat(result.headers().allValues("Set-Cookie")).hasSize(2).allSatisfy(value -> {
					assertThat(value).contains("Max-Age=0", "Path=/", "HttpOnly", "Secure", "SameSite=Lax");
				});
				assertThat(
					result.headers().allValues("Set-Cookie").stream().map(MockCookie::parse).map(MockCookie::getName))
					.containsExactlyInAnyOrder(JwtCookieAuthenticator.COOKIE_NAME, CsrfCookie.NAME);
				for (var tab : List.of(a, b, c)) {
					assertThat(tab.closed.get(5, TimeUnit.SECONDS)).isEqualTo(4401);
				}
				assertThat(redis.hasKey(sessions)).isFalse();
				assertThat(redis.getExpire(revoked)).isBetween(1L, 300L);
				assertThat(getCsrf(http, api, access).statusCode()).isEqualTo(401);
				assertThatThrownBy(() -> connect(http, chat1, access, csrf))
					.hasCauseInstanceOf(WebSocketHandshakeException.class)
					.satisfies(ex -> assertThat(((WebSocketHandshakeException)ex.getCause()).getResponse().statusCode())
						.isEqualTo(401));
				assertThat(logout(http, api, access, csrf).statusCode()).isEqualTo(204);
				assertThat(getCsrf(http, api, other).statusCode()).isEqualTo(200);
				assertThat(separateLogin.closed).isNotDone();
			} finally {
				redis.delete(revoked);
			}
		}
	}

	@Test
	void retriesAfterDelayedChatConfirmation(
		@TempDir
		Path directory) throws Exception {
		try (var api = start("api", directory); var http = HttpClient.newHttpClient()) {
			var cookie = api.getBean(ServiceJwtIssuer.class).issueCookie(42);
			String access = cookie.getName() + "=" + cookie.getValue();
			var claims = SignedJWT.parse(cookie.getValue()).getJWTClaimsSet();
			var user = new JwtPrincipal(42L, claims.getJWTID(), claims.getExpirationTime().toInstant());
			var connections = api.getBean(JwtChatConnections.class);
			var csrf = MockCookie.parse(getCsrf(http, api, access).headers().firstValue("Set-Cookie").orElseThrow());
			try {
				assertThat(connections.register(user, "unconfirmed")).isTrue();
				var result = logout(http, api, access, csrf);
				assertThat(result.statusCode()).isEqualTo(503);
				assertThat(result.headers().allValues("Set-Cookie")).isEmpty();
				assertThat(getCsrf(http, api, access).statusCode()).isEqualTo(401);
				connections.unregister(user, "unconfirmed");
				assertThat(logout(http, api, access, csrf).statusCode()).isEqualTo(204);
			} finally {
				connections.unregister(user, "unconfirmed");
				api.getBean(StringRedisTemplate.class).delete("auth:jwt:revoked:" + user.tokenId());
			}
		}
	}

	private ConfigurableApplicationContext start(String role, Path directory) throws Exception {
		var settings = keys.properties();
		if ("api".equals(role)) {
			settings.putAll(keys.issuanceProperties(directory));
			settings.put("qkok.auth.google.enabled", "true");
			settings.put("qkok.auth.google.client-id", "logout-test");
			settings.put("qkok.auth.google.client-secret", "test-only");
			settings.put("qkok.auth.google.callback-uri", ORIGIN + GoogleLoginSettings.CALLBACK_PATH);
		}
		var args = new ArrayList<>(List.of("--server.port=0", "--qkok.chat.allowed-origins=" + ORIGIN));
		settings.forEach((name, value) -> args.add("--" + name + "=" + value));
		return new SpringApplicationBuilder(PlatformApplication.class).profiles(role).run(args.toArray(String[]::new));
	}

	private HttpResponse<Void> getCsrf(HttpClient http, ConfigurableApplicationContext api, String access)
		throws Exception {
		var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port(api) + "/api/csrf"))
			.timeout(Duration.ofSeconds(5)).header("Cookie", access).GET().build();
		return http.send(request, HttpResponse.BodyHandlers.discarding());
	}

	private HttpResponse<Void> logout(HttpClient http, ConfigurableApplicationContext api, String access,
		MockCookie csrf)
		throws Exception {
		var builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port(api) + "/api/logout"))
			.timeout(Duration.ofSeconds(8)).POST(HttpRequest.BodyPublishers.noBody());
		if (csrf != null) {
			builder.header(CsrfCookie.HEADER, csrf.getValue());
			access += "; " + csrf.getName() + "=" + csrf.getValue();
		}
		return http.send(builder.header("Cookie", access).build(), HttpResponse.BodyHandlers.discarding());
	}

	private String port(ConfigurableApplicationContext app) {
		return app.getEnvironment().getRequiredProperty("local.server.port");
	}

	private Tab connect(HttpClient http, ConfigurableApplicationContext chat, String access, MockCookie csrf)
		throws Exception {
		String cookies = access + "; " + csrf.getName() + "=" + csrf.getValue();
		var tab = new Tab();
		tab.socket = http.newWebSocketBuilder().header("Cookie", cookies).header("Origin", ORIGIN)
			.buildAsync(URI.create("ws://localhost:" + port(chat) + "/ws"), tab).get(5, TimeUnit.SECONDS);
		tab.socket.sendText(
			"CONNECT\naccept-version:1.2\nhost:localhost\n" + CsrfCookie.HEADER + ":" + csrf.getValue() + "\n\n\0",
			true).join();
		assertThat(tab.connected.get(5, TimeUnit.SECONDS)).startsWith("CONNECTED");
		return tab;
	}

	private static final class Tab implements WebSocket.Listener, AutoCloseable {
		private final CompletableFuture<String> connected = new CompletableFuture<>();
		private final CompletableFuture<Integer> closed = new CompletableFuture<>();
		private WebSocket socket;

		@Override
		public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
			connected.complete(data.toString());
			webSocket.request(1);
			return null;
		}

		@Override
		public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
			closed.complete(statusCode);
			return null;
		}

		@Override
		public void close() {
			socket.abort();
		}
	}
}
