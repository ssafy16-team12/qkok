package com.team12.platform.auth.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockCookie;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.team12.platform.auth.repository.AuthUserRepository.UserAccount;
import com.team12.platform.auth.service.AuthAccountService;
import com.team12.platform.common.security.CsrfCookie;
import com.team12.platform.common.security.JwtCookieAuthenticator;
import com.team12.platform.room.repository.RoomRepository;

import jakarta.servlet.Filter;
import jakarta.servlet.http.Cookie;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("api")
@Import(GoogleLoginTest.TestGoogleRegistration.class)
class GoogleLoginTest {
	private static final String APP_URL = "https://qkok.example";
	private static final String GOOGLE_CLIENT = "qkok-test-client";
	private static final String GOOGLE_SUBJECT = "google-user-42";
	private static final RSAKey APP_KEY = testKey("qkok-test-key");
	private static final RSAKey GOOGLE_KEY = testKey("google-test-key");
	private static final Path PRIVATE_KEY = keyFile(privatePem(APP_KEY));
	private static final Path PUBLIC_KEYS = keyFile(new JWKSet(APP_KEY.toPublicJWK()).toString());
	private static final GoogleEndpoint GOOGLE = new GoogleEndpoint();

	@Autowired
	private WebApplicationContext context;

	@LocalServerPort
	private int port;

	@MockitoBean
	private AuthAccountService accounts;

	@MockitoBean
	private RoomRepository rooms;

	@MockitoBean
	private PlatformTransactionManager transactionManager;

	private MockMvc mvc;

	@DynamicPropertySource
	static void settings(DynamicPropertyRegistry registry) {
		registry.add("qkok.auth.google.enabled", () -> true);
		registry.add("qkok.auth.google.client-id", () -> GOOGLE_CLIENT);
		registry.add("qkok.auth.google.client-secret", () -> "google-test-secret");
		registry.add("qkok.auth.google.callback-uri", () -> APP_URL + GoogleLoginSettings.CALLBACK_PATH);
		registry.add("qkok.auth.jwt.enabled", () -> true);
		registry.add("qkok.auth.jwt.issuer", () -> APP_URL);
		registry.add("qkok.auth.jwt.audience", () -> "qkok");
		registry.add("qkok.auth.jwt.max-lifetime", () -> "15m");
		registry.add("qkok.auth.jwt.public-keys", () -> PUBLIC_KEYS.toUri().toString());
		registry.add("qkok.auth.jwt.issuance.key-id", APP_KEY::getKeyID);
		registry.add("qkok.auth.jwt.issuance.private-key", () -> PRIVATE_KEY.toUri().toString());
	}

	@BeforeEach
	void setUp() {
		mvc = MockMvcBuilders.webAppContextSetup(context)
			.addFilters(context.getBean("springSecurityFilterChain", Filter.class))
			.build();
	}

	@AfterAll
	static void stopGoogle() {
		GOOGLE.server.stop(0);
	}

	@Test
	void restoresLoginFromTheCookieIssuedAtTheGoogleCallback() throws Exception {
		LoginAttempt attempt = startLogin();
		GOOGLE.idToken = googleIdToken(attempt.nonce());
		when(accounts.signInWithGoogle(GOOGLE_SUBJECT, "테스트 사용자")).thenReturn(42L);
		when(accounts.currentUser(42L)).thenReturn(Optional.of(new UserAccount(42, "저장된 닉네임", "google")));

		var response = mvc.perform(get(callback()).session(attempt.session()).param("code", "google-code")
			.param("state", attempt.state()))
			.andExpect(redirectedUrl("/"))
			.andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("SameSite=Lax")))
			.andReturn().getResponse();
		MockCookie cookie = MockCookie.parse(response.getHeader(HttpHeaders.SET_COOKIE));
		assertThat(cookie.getName()).isEqualTo(JwtCookieAuthenticator.COOKIE_NAME);
		assertThat(cookie.getPath()).isEqualTo("/");
		assertThat(cookie.getMaxAge()).isEqualTo(900);
		assertThat(cookie.isHttpOnly()).isTrue();
		assertThat(cookie.getSecure()).isTrue();
		assertThat(cookie.getDomain()).isNull();
		assertThat(attempt.session().isInvalid()).isTrue();

		mvc.perform(get("/api/me").cookie(cookie))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.id").value(42))
			.andExpect(jsonPath("$.nickname").value("저장된 닉네임"))
			.andExpect(jsonPath("$.provider").value("google"));
		try (var http = HttpClient.newHttpClient()) {
			var rest = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/me"))
				.timeout(Duration.ofSeconds(5))
				.header(HttpHeaders.COOKIE, cookie.getName() + "=" + cookie.getValue())
				.build(), HttpResponse.BodyHandlers.ofString());
			assertThat(rest.statusCode()).isEqualTo(200);
			assertThat(JsonMapper.builder().build().readTree(rest.body()).get("id").asInt()).isEqualTo(42);
		}
		mvc.perform(post("/api/events").cookie(cookie).contentType(MediaType.APPLICATION_JSON)
			.content("{\"title\":\"행사\"}"))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("FORBIDDEN"));
		mvc.perform(get(callback()).param("code", "google-code").param("state", attempt.state()))
			.andExpect(redirectedUrl("/?login=failed"))
			.andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
	}

	@Test
	void authenticatesBeforeCsrfAndTitleValidation() throws Exception {
		mvc.perform(post("/api/events").contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"\"}"))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
		mvc.perform(get("/api/csrf")).andExpect(status().isUnauthorized());
		verifyNoInteractions(rooms);
	}

	@Test
	void requiresTheIssuedCsrfTokenInTheHeaderBeforeCreatingAnEvent() throws Exception {
		Instant now = Instant.now();
		String jwt = sign(APP_KEY, new JWTClaimsSet.Builder().issuer(APP_URL).audience("qkok").subject("42")
			.jwtID("csrf-test").issueTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(60))).build());
		var access = new Cookie(JwtCookieAuthenticator.COOKIE_NAME, jwt);
		var response = mvc.perform(get("/api/csrf").cookie(access))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
			.andExpect(jsonPath("$.headerName").value(CsrfCookie.HEADER))
			.andReturn().getResponse();
		MockCookie csrf = MockCookie.parse(response.getHeader(HttpHeaders.SET_COOKIE));
		assertThat(csrf.getName()).isEqualTo(CsrfCookie.NAME);
		assertThat(csrf.getPath()).isEqualTo("/");
		assertThat(csrf.getDomain()).isNull();
		assertThat(csrf.getSecure()).isTrue();
		assertThat(csrf.isHttpOnly()).isTrue();
		assertThat(JsonMapper.builder().build().readTree(response.getContentAsString()).get("token").asString())
			.isEqualTo(csrf.getValue());

		mvc.perform(post("/api/events").cookie(access, csrf).param("_csrf", csrf.getValue())
			.contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"행사\"}"))
			.andExpect(status().isForbidden());
		mvc.perform(post("/api/events").cookie(access, csrf).header(CsrfCookie.HEADER, "different")
			.contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"행사\"}"))
			.andExpect(status().isForbidden());
		mvc.perform(post("/api/events").cookie(access, csrf).header(CsrfCookie.HEADER, csrf.getValue(), csrf.getValue())
			.contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"행사\"}"))
			.andExpect(status().isForbidden());
		mvc.perform(post("/api/events").cookie(access, csrf).header(CsrfCookie.HEADER, csrf.getValue())
			.contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"" + "가".repeat(201) + "\"}"))
			.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
		verifyNoInteractions(rooms);
		when(rooms.insertRoom(eq(42L), eq("행사"), anyString())).thenReturn(Optional.of(17L));
		mvc.perform(post("/api/events").cookie(access, csrf).header(CsrfCookie.HEADER, csrf.getValue())
			.contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"  행사  \"}"))
			.andExpect(status().isCreated()).andExpect(jsonPath("$.id").value(17));
	}

	@Test
	void rejectsMissingAndMismatchedStateBeforeSigningIn() throws Exception {
		LoginAttempt omitted = startLogin();
		mvc.perform(get(callback()).session(omitted.session()).param("code", "google-code"))
			.andExpect(redirectedUrl("/?login=failed"))
			.andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));

		LoginAttempt mismatched = startLogin();
		mvc.perform(get(callback()).session(mismatched.session()).param("code", "google-code")
			.param("state", "different-state"))
			.andExpect(redirectedUrl("/?login=failed"))
			.andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
		verifyNoInteractions(accounts);
	}

	@Test
	void rejectsMissingAndExpiredCookiesAsRestErrors() throws Exception {
		mvc.perform(get("/api/me"))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

		Instant now = Instant.now();
		String expired = sign(APP_KEY, new JWTClaimsSet.Builder().issuer(APP_URL).audience("qkok").subject("42")
			.jwtID("expired-test").issueTime(Date.from(now.minusSeconds(20)))
			.expirationTime(Date.from(now.minusSeconds(1))).build());
		mvc.perform(get("/api/me").cookie(new Cookie(JwtCookieAuthenticator.COOKIE_NAME, expired)))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
		verifyNoInteractions(accounts);
	}

	private LoginAttempt startLogin() throws Exception {
		var result = mvc.perform(get(URI.create(APP_URL + GoogleLoginSettings.LOGIN_PATH)))
			.andExpect(status().is3xxRedirection())
			.andReturn();
		var params = UriComponentsBuilder.fromUriString(result.getResponse().getRedirectedUrl()).build()
			.getQueryParams();
		return new LoginAttempt((MockHttpSession)result.getRequest().getSession(false),
			UriUtils.decode(params.getFirst("state"), StandardCharsets.UTF_8),
			UriUtils.decode(params.getFirst("nonce"), StandardCharsets.UTF_8));
	}

	private static URI callback() {
		return URI.create(APP_URL + GoogleLoginSettings.CALLBACK_PATH);
	}

	private static String googleIdToken(String nonce) throws JOSEException {
		Instant now = Instant.now();
		return sign(GOOGLE_KEY, new JWTClaimsSet.Builder().issuer(GOOGLE.origin()).audience(GOOGLE_CLIENT)
			.subject(GOOGLE_SUBJECT).claim("name", "테스트 사용자").claim("nonce", nonce)
			.issueTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(60))).build());
	}

	private static String sign(RSAKey key, JWTClaimsSet claims) throws JOSEException {
		var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims);
		jwt.sign(new RSASSASigner(key));
		return jwt.serialize();
	}

	private static RSAKey testKey(String keyId) {
		try {
			return new RSAKeyGenerator(2048).keyID(keyId).generate();
		} catch (JOSEException ex) {
			throw new ExceptionInInitializerError(ex);
		}
	}

	private static String privatePem(RSAKey key) {
		try {
			String base64 = Base64.getMimeEncoder(64, new byte[] {'\n'})
				.encodeToString(key.toPrivateKey().getEncoded());
			return "-----BEGIN PRIVATE KEY-----\n" + base64 + "\n-----END PRIVATE KEY-----\n";
		} catch (JOSEException ex) {
			throw new ExceptionInInitializerError(ex);
		}
	}

	private static Path keyFile(String contents) {
		try {
			Path file = Files.createTempFile("qkok-login-test-", ".key");
			file.toFile().deleteOnExit();
			return Files.writeString(file, contents);
		} catch (IOException ex) {
			throw new ExceptionInInitializerError(ex);
		}
	}

	private record LoginAttempt(MockHttpSession session, String state, String nonce) {
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class TestGoogleRegistration {
		@Bean
		@Primary
		ClientRegistrationRepository testGoogle() {
			String origin = GOOGLE.origin();
			var registration = ClientRegistration.withRegistrationId("google")
				.clientId(GOOGLE_CLIENT)
				.clientSecret("google-test-secret")
				.authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
				.redirectUri(callback().toString())
				.scope("openid", "profile")
				.authorizationUri(origin + "/authorize")
				.tokenUri(origin + "/token")
				.jwkSetUri(origin + "/jwks")
				.issuerUri(origin)
				.userNameAttributeName("sub")
				.clientName("Test Google")
				.build();
			return new InMemoryClientRegistrationRepository(registration);
		}
	}

	private static final class GoogleEndpoint {
		private final HttpServer server;
		private volatile String idToken = "";

		GoogleEndpoint() {
			try {
				server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
				server.createContext("/jwks", exchange -> send(exchange, new JWKSet(GOOGLE_KEY.toPublicJWK())
					.toString().getBytes(StandardCharsets.UTF_8)));
				server.createContext("/token",
					exchange -> send(exchange, JsonMapper.builder().build().writeValueAsBytes(
						Map.of("access_token", "google-test-access", "token_type", "Bearer", "expires_in", 60,
							"scope", "openid profile", "id_token", idToken))));
				server.start();
			} catch (IOException ex) {
				throw new ExceptionInInitializerError(ex);
			}
		}

		String origin() {
			return "http://127.0.0.1:" + server.getAddress().getPort();
		}

		private static void send(HttpExchange exchange, byte[] content) throws IOException {
			try (exchange) {
				exchange.getRequestBody().readAllBytes();
				exchange.getResponseHeaders().add("Content-Type", "application/json");
				exchange.sendResponseHeaders(200, content.length);
				exchange.getResponseBody().write(content);
			}
		}
	}
}
