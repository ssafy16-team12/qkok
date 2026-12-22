package com.team12.platform.auth.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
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
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.Date;
import java.util.List;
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
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockCookie;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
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
import com.team12.platform.auth.service.ActiveHostedEventException;
import com.team12.platform.auth.service.AuthAccountService;
import com.team12.platform.auth.service.AuthAccountService.Withdrawal;
import com.team12.platform.auth.service.InvalidNicknameException;
import com.team12.platform.common.security.CsrfCookie;
import com.team12.platform.common.security.JwtChatConnections;
import com.team12.platform.common.security.JwtCookieAuthenticator;
import com.team12.platform.common.security.JwtRevocations;
import com.team12.platform.common.security.ServiceJwtIssuer;
import com.team12.platform.giveaway.service.BoardService;
import com.team12.platform.giveaway.service.BoardService.Board;
import com.team12.platform.giveaway.service.CouponService;
import com.team12.platform.giveaway.service.CouponService.CouponStock;
import com.team12.platform.giveaway.service.CouponService.RegisteredCoupons;
import com.team12.platform.giveaway.service.GiveawayService;
import com.team12.platform.giveaway.service.GiveawayService.ClosedGiveaway;
import com.team12.platform.giveaway.service.GiveawayService.PreparedGiveaway;
import com.team12.platform.giveaway.service.GiveawayService.StartedGiveaway;
import com.team12.platform.giveaway.service.WinnerCouponService;
import com.team12.platform.giveaway.service.WinnerCouponService.ClaimedWin;
import com.team12.platform.giveaway.service.WinnerCouponService.OpenedCoupon;
import com.team12.platform.notify.repository.NotificationRepository;
import com.team12.platform.notify.repository.NotificationRepository.NotificationRow;
import com.team12.platform.question.answer.AnswerService;
import com.team12.platform.question.repository.AnswerRepository.Answer;
import com.team12.platform.question.repository.MyQuestionRepository;
import com.team12.platform.question.repository.QuestionGroupRepository;
import com.team12.platform.question.repository.QuestionGroupRepository.EventQuestionGroups;
import com.team12.platform.question.repository.QuestionGroupRepository.QuestionGroup;
import com.team12.platform.question.repository.UnassignedQuestionRepository;
import com.team12.platform.question.repository.UnassignedQuestionRepository.EventQuestions;
import com.team12.platform.question.repository.UnassignedQuestionRepository.Item;
import com.team12.platform.room.repository.RoomRepository;
import com.team12.platform.room.repository.RoomRepository.RoomSummary;
import com.team12.platform.room.service.RoomEndService;
import com.team12.platform.room.service.RoomEndService.EndedRoom;
import com.team12.platform.room.service.RoomParticipationService;
import com.team12.platform.room.service.RoomParticipationService.JoinedRoom;
import com.team12.platform.room.service.RoomParticipationService.Role;
import com.team12.platform.room.service.RoomParticipationService.RoomVisit;
import com.team12.platform.room.service.RoomStartService;
import com.team12.platform.room.service.RoomStartService.StartedRoom;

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

	@Autowired
	private ServiceJwtIssuer jwtIssuer;

	@LocalServerPort
	private int port;

	@MockitoBean
	private MyQuestionRepository myQuestions;

	@MockitoBean
	private NotificationRepository notificationRows;

	@MockitoBean
	private AuthAccountService accounts;

	@MockitoBean
	private JwtRevocations revocations;

	@MockitoBean
	private JwtChatConnections connections;

	@MockitoBean
	private UnassignedQuestionRepository unassigned;

	@MockitoBean
	private QuestionGroupRepository questionGroups;

	@MockitoBean
	private RoomParticipationService participation;

	@MockitoBean
	private RoomStartService starts;

	@MockitoBean
	private AnswerService answers;

	@MockitoBean
	private RoomEndService ends;

	@MockitoBean
	private RoomRepository rooms;

	@MockitoBean
	private CouponService coupons;

	@MockitoBean
	private WinnerCouponService winnerCoupons;

	@MockitoBean
	private GiveawayService giveaways;

	@MockitoBean
	private BoardService boards;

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
	void usesTheVerifiedUserToJoinReadAndStartAnEvent() throws Exception {
		var issued = jwtIssuer.issueCookie(42);
		var access = new Cookie(issued.getName(), issued.getValue());
		var response = mvc.perform(get("/api/csrf").cookie(access))
			.andExpect(status().isOk()).andReturn().getResponse();
		var csrf = MockCookie.parse(response.getHeader(HttpHeaders.SET_COOKIE));
		var visit = new RoomVisit(17, "행사", "SCHEDULED", Role.HOST, List.of());
		when(participation.join(17, 42)).thenReturn(visit);
		when(participation.findJoinedRoom(17, 42)).thenReturn(visit);
		when(starts.start(17, 42)).thenReturn(new StartedRoom(17, "LIVE", OffsetDateTime.now()));

		mvc.perform(post("/api/events/17/join").param("userId", "99").cookie(access, csrf)
			.header(CsrfCookie.HEADER, csrf.getValue()))
			.andExpect(status().isOk()).andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
			.andExpect(jsonPath("$.myRole").value("HOST"));
		mvc.perform(get("/api/events/17").param("userId", "99").cookie(access))
			.andExpect(status().isOk()).andExpect(jsonPath("$.myRole").value("HOST"));
		mvc.perform(head("/api/events/17").cookie(access)).andExpect(status().isOk());
		mvc.perform(post("/api/events/17/start").param("userId", "99").cookie(access, csrf)
			.header(CsrfCookie.HEADER, csrf.getValue()))
			.andExpect(status().isOk()).andExpect(jsonPath("$.status").value("LIVE"));
	}

	@Test
	void returnsOnlyTheCommonErrorAndKeepsCookiesWhenRevocationLookupFails() throws Exception {
		var issued = jwtIssuer.issueCookie(42);
		doThrow(new RedisConnectionFailureException("redis-internal"))
			.doThrow(new IllegalStateException("unknown state")).when(revocations).requireActive(any());
		var json = JsonMapper.builder().build();
		var expected = json.readTree("""
			{"code":"AUTH_UNAVAILABLE","message":"인증 상태를 확인할 수 없습니다. 잠시 후 다시 시도해 주세요."}
			""");
		try (var http = HttpClient.newHttpClient()) {
			for (String path : List.of("/api/me", "/api/csrf")) {
				var response = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
					.timeout(Duration.ofSeconds(5))
					.header(HttpHeaders.COOKIE, issued.getName() + "=" + issued.getValue())
					.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
				assertThat(response.statusCode()).isEqualTo(503);
				assertThat(response.headers().firstValue(HttpHeaders.CONTENT_TYPE)).hasValueSatisfying(
					type -> assertThat(type).startsWith(MediaType.APPLICATION_JSON_VALUE));
				assertThat(response.headers().allValues(HttpHeaders.SET_COOKIE)).isEmpty();
				assertThat(json.readTree(response.body())).isEqualTo(expected);
			}
		}
		verifyNoInteractions(accounts);
	}

	@Test
	void rejectsUnauthenticatedLogoutAndRequiresMatchingCsrf() throws Exception {
		var issued = jwtIssuer.issueCookie(42);
		var access = new Cookie(issued.getName(), issued.getValue());
		mvc.perform(post("/api/logout")).andExpect(status().isUnauthorized());
		mvc.perform(post("/api/logout").cookie(new Cookie(issued.getName(), "invalid")))
			.andExpect(status().isUnauthorized());
		mvc.perform(post("/api/logout").cookie(access)).andExpect(status().isForbidden());
		mvc.perform(post("/api/logout").cookie(access, new Cookie(CsrfCookie.NAME, "one"))
			.header(CsrfCookie.HEADER, "two")).andExpect(status().isForbidden());
		verifyNoInteractions(revocations, connections);
	}

	@Test
	void keepsCookiesForRetryWhenLogoutCannotBeConfirmed() throws Exception {
		var issued = jwtIssuer.issueCookie(42);
		var access = new Cookie(issued.getName(), issued.getValue());
		var response = mvc.perform(get("/api/csrf").cookie(access))
			.andExpect(status().isOk()).andReturn().getResponse();
		var csrf = MockCookie.parse(response.getHeader(HttpHeaders.SET_COOKIE));
		doThrow(new RedisConnectionFailureException("offline")).doNothing().when(revocations).revoke(any());
		mvc.perform(post("/api/logout").cookie(access, csrf).header(CsrfCookie.HEADER, csrf.getValue()))
			.andExpect(status().isServiceUnavailable())
			.andExpect(jsonPath("$.code").value("LOGOUT_UNAVAILABLE"))
			.andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
		when(connections.allClosed(any())).thenReturn(true);
		mvc.perform(post("/api/logout").cookie(access, csrf).header(CsrfCookie.HEADER, csrf.getValue()))
			.andExpect(status().isNoContent());
	}

	@Test
	void updatesOnlyTheVerifiedUsersNicknameWithCsrf() throws Exception {
		var access = accessCookie(42);
		var csrf = csrf(access);
		mvc.perform(patch("/api/me").contentType(MediaType.APPLICATION_JSON).content("{\"nickname\":\"새 이름\"}"))
			.andExpect(status().isUnauthorized());
		mvc.perform(patch("/api/me").cookie(access).contentType(MediaType.APPLICATION_JSON)
			.content("{\"nickname\":\"새 이름\"}")).andExpect(status().isForbidden());
		verifyNoInteractions(accounts);

		when(accounts.updateNickname(42L, "새 이름")).thenReturn(Optional.of(new UserAccount(42, "새 이름", "google")));
		mvc.perform(patch("/api/me").cookie(access, csrf).header(CsrfCookie.HEADER, csrf.getValue())
			.contentType(MediaType.APPLICATION_JSON).content("{\"id\":7,\"nickname\":\"새 이름\"}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.id").value(42))
			.andExpect(jsonPath("$.nickname").value("새 이름"));

		when(accounts.updateNickname(42L, "가")).thenThrow(new InvalidNicknameException());
		mvc.perform(patch("/api/me").cookie(access, csrf).header(CsrfCookie.HEADER, csrf.getValue())
			.contentType(MediaType.APPLICATION_JSON).content("{\"nickname\":\"가\"}"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
	}

	@Test
	void withdrawalRequiresCsrfAndClearsCookiesAfterClosingTheSession() throws Exception {
		var access = accessCookie(42);
		var csrf = csrf(access);
		mvc.perform(delete("/api/me")).andExpect(status().isUnauthorized());
		mvc.perform(delete("/api/me").cookie(access)).andExpect(status().isForbidden());
		verifyNoInteractions(accounts, connections);

		when(accounts.withdraw(42L)).thenReturn(Withdrawal.WITHDRAWN);
		when(connections.allClosed(any())).thenReturn(true);
		var response = mvc.perform(delete("/api/me").cookie(access, csrf).header(CsrfCookie.HEADER, csrf.getValue()))
			.andExpect(status().isNoContent())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
			.andReturn().getResponse();
		assertThat(response.getHeaders(HttpHeaders.SET_COOKIE)).hasSize(2)
			.allSatisfy(cookie -> assertThat(cookie).contains("Max-Age=0"));
		verify(revocations).revoke(any());
	}

	@Test
	void hostOfAnActiveEventKeepsTheSession() throws Exception {
		var access = accessCookie(42);
		var csrf = csrf(access);
		when(accounts.withdraw(42L)).thenThrow(new ActiveHostedEventException());
		mvc.perform(delete("/api/me").cookie(access, csrf).header(CsrfCookie.HEADER, csrf.getValue()))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("ACTIVE_HOSTED_EVENT"))
			.andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
		verify(revocations, never()).revoke(any());
	}

	@Test
	void revokedTokenOnlyRetriesTheCleanupOfAWithdrawnAccount() throws Exception {
		var access = accessCookie(42);
		var csrf = csrf(access);
		doThrow(new BadJwtException("revoked")).when(revocations).requireActive(any());
		when(accounts.currentUser(42L)).thenReturn(Optional.of(new UserAccount(42, "남은 사용자", "google")));
		mvc.perform(delete("/api/me").cookie(access, csrf).header(CsrfCookie.HEADER, csrf.getValue()))
			.andExpect(status().isUnauthorized());
		verify(accounts, never()).withdraw(anyLong());
		verify(revocations, never()).revoke(any());

		when(accounts.currentUser(42L)).thenReturn(Optional.empty());
		when(connections.allClosed(any())).thenReturn(true);
		mvc.perform(delete("/api/me").cookie(access, csrf).header(CsrfCookie.HEADER, csrf.getValue()))
			.andExpect(status().isNoContent());
		verify(accounts, never()).withdraw(anyLong());
		verify(revocations).revoke(any());
	}

	private Cookie accessCookie(long userId) {
		var issued = jwtIssuer.issueCookie(userId);
		return new Cookie(issued.getName(), issued.getValue());
	}

	private MockCookie csrf(Cookie access) throws Exception {
		var response = mvc.perform(get("/api/csrf").cookie(access))
			.andExpect(status().isOk()).andReturn().getResponse();
		return MockCookie.parse(response.getHeader(HttpHeaders.SET_COOKIE));
	}

	@Test
	void endUsesOnlyTheSignedInHostAndDoesNotExposeTheStreamBoundary() throws Exception {
		var issued = jwtIssuer.issueCookie(42);
		var access = new Cookie(issued.getName(), issued.getValue());
		var response = mvc.perform(get("/api/csrf").cookie(access)).andReturn().getResponse();
		var csrf = MockCookie.parse(response.getHeader(HttpHeaders.SET_COOKIE));
		when(ends.end(17, 42)).thenReturn(new EndedRoom(17, "ENDED", OffsetDateTime.now()));
		mvc.perform(post("/api/events/17/end").param("userId", "99").cookie(access, csrf)
			.header(CsrfCookie.HEADER, csrf.getValue()))
			.andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ENDED"))
			.andExpect(jsonPath("$.id").value(17)).andExpect(jsonPath("$.endedAt").exists())
			.andExpect(jsonPath("$.endStreamId").doesNotExist());
	}

	@Test
	void rejectsInvalidRoomCredentialsBeforeTheRoomServicesRun() throws Exception {
		var issued = jwtIssuer.issueCookie(42);
		var access = new Cookie(issued.getName(), issued.getValue());
		var invalid = new Cookie(issued.getName(), "invalid");
		mvc.perform(get("/api/events/17")).andExpect(status().isUnauthorized());
		mvc.perform(head("/api/events/17")).andExpect(status().isUnauthorized());
		mvc.perform(get("/api/events/17").cookie(invalid)).andExpect(status().isUnauthorized());
		for (String action : List.of("join", "start", "end")) {
			String path = "/api/events/17/" + action;
			mvc.perform(post(path)).andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
			mvc.perform(post(path).cookie(invalid)).andExpect(status().isUnauthorized());
			mvc.perform(post(path).cookie(access)).andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("FORBIDDEN"));
			mvc.perform(post(path).cookie(access, new Cookie(CsrfCookie.NAME, "one"))
				.header(CsrfCookie.HEADER, "two")).andExpect(status().isForbidden());
		}
		verifyNoInteractions(participation, starts, ends);
	}

	@Test
	void restoresTheProxyAddressInLoginRedirectsBehindAnHttpsProxy() throws Exception {
		try (var http = HttpClient.newHttpClient()) {
			var response = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port
				+ GoogleLoginSettings.CALLBACK_PATH + "?code=google-code&state=unknown"))
				.timeout(Duration.ofSeconds(5))
				.header("X-Forwarded-Proto", "https")
				.header("X-Forwarded-Host", "localhost:58443")
				.build(), HttpResponse.BodyHandlers.discarding());

			assertThat(response.statusCode()).isEqualTo(302);
			assertThat(response.headers().firstValue(HttpHeaders.LOCATION))
				.hasValue("https://localhost:58443/?login=failed");
		}
	}

	@Test
	void keepsTheJoinCodeLookupPublic() throws Exception {
		when(rooms.findByJoinCode("QKQK2345")).thenReturn(Optional.of(new RoomSummary(17, "행사", "LIVE")));
		mvc.perform(get("/api/events/by-code/QKQK2345"))
			.andExpect(status().isOk()).andExpect(jsonPath("$.id").value(17));
	}

	@Test
	void preparesGiveawayOnlyForVerifiedUserWithCsrf() throws Exception {
		var issued = jwtIssuer.issueCookie(42);
		var access = new Cookie(issued.getName(), issued.getValue());
		var csrf = MockCookie.parse(mvc.perform(get("/api/csrf").cookie(access))
			.andExpect(status().isOk()).andReturn().getResponse().getHeader(HttpHeaders.SET_COOKIE));
		when(giveaways.prepare(42, 3, "FIRST_COME", "커피", 5)).thenReturn(new PreparedGiveaway(11, "SCHEDULED"));
		String body = """
			{"type":"FIRST_COME","prizeName":"커피","capacity":5}
			""";

		mvc.perform(post("/api/events/3/giveaways").contentType(MediaType.APPLICATION_JSON).content(body))
			.andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
		mvc.perform(post("/api/events/3/giveaways").contentType(MediaType.APPLICATION_JSON).content(body)
			.cookie(access)).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
		verifyNoInteractions(giveaways);

		mvc.perform(post("/api/events/3/giveaways").contentType(MediaType.APPLICATION_JSON).content(body)
			.cookie(access, csrf).header(CsrfCookie.HEADER, csrf.getValue()))
			.andExpect(status().isCreated()).andExpect(jsonPath("$.id").value(11));
	}

	@Test
	void connectsGiveawayLifecycleRoutesToTheVerifiedUser() throws Exception {
		var issued = jwtIssuer.issueCookie(42);
		var access = new Cookie(issued.getName(), issued.getValue());
		var csrf = MockCookie.parse(mvc.perform(get("/api/csrf").cookie(access))
			.andExpect(status().isOk()).andReturn().getResponse().getHeader(HttpHeaders.SET_COOKIE));
		when(giveaways.start(42, 11)).thenReturn(new StartedGiveaway(11, "OPEN", null));
		when(giveaways.close(42, 12)).thenReturn(new ClosedGiveaway(12, "CLOSED", 0L));
		when(giveaways.findCards(42, 3)).thenReturn(List.of());

		for (String path : List.of("/api/giveaways/11/start", "/api/giveaways/12/close")) {
			mvc.perform(post(path)).andExpect(status().isUnauthorized());
			mvc.perform(post(path).cookie(access)).andExpect(status().isForbidden());
		}
		mvc.perform(get("/api/events/3/giveaways")).andExpect(status().isUnauthorized());
		verifyNoInteractions(giveaways);

		mvc.perform(post("/api/giveaways/11/start").cookie(access, csrf).header(CsrfCookie.HEADER, csrf.getValue()))
			.andExpect(status().isOk()).andExpect(jsonPath("$.status").value("OPEN"));
		mvc.perform(post("/api/giveaways/12/close").cookie(access, csrf).header(CsrfCookie.HEADER, csrf.getValue()))
			.andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CLOSED"));
		mvc.perform(get("/api/events/3/giveaways").cookie(access)).andExpect(status().isOk());
	}

	@Test
	void connectsTheBoardToTheVerifiedUser() throws Exception {
		var issued = jwtIssuer.issueCookie(42);
		var access = new Cookie(issued.getName(), issued.getValue());
		when(boards.findBoard(42, 3)).thenReturn(new Board(List.of()));

		mvc.perform(get("/api/events/3/board")).andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
		mvc.perform(get("/api/events/3/board").cookie(new Cookie(issued.getName(), "invalid")))
			.andExpect(status().isUnauthorized());
		verifyNoInteractions(boards);

		mvc.perform(get("/api/events/3/board").cookie(access)).andExpect(status().isOk())
			.andExpect(jsonPath("$.giveaways").isEmpty());
		mvc.perform(head("/api/events/3/board").cookie(access)).andExpect(status().isOk());
	}

	@Test
	void connectsCouponRoutesToTheVerifiedUserWithCsrfForChanges() throws Exception {
		var issued = jwtIssuer.issueCookie(42);
		var access = new Cookie(issued.getName(), issued.getValue());
		var csrf = MockCookie.parse(mvc.perform(get("/api/csrf").cookie(access))
			.andExpect(status().isOk()).andReturn().getResponse().getHeader(HttpHeaders.SET_COOKIE));
		when(winnerCoupons.findWins(42, null)).thenReturn(List.of());
		when(winnerCoupons.openCoupon(42, 7)).thenReturn(new OpenedCoupon(URI.create("https://s3.example/k"), null));
		when(winnerCoupons.claim(42, 7)).thenReturn(new ClaimedWin(7, "CLAIMED", Instant.now()));
		when(coupons.findStock(42, 5)).thenReturn(new CouponStock(0, List.of()));
		when(coupons.register(eq(42L), eq(5L), anyList(), isNull()))
			.thenReturn(new RegisteredCoupons(List.of(11L), List.of()));

		mvc.perform(get("/api/me/wins").cookie(access)).andExpect(status().isOk());
		mvc.perform(head("/api/me/wins").cookie(access)).andExpect(status().isOk());
		mvc.perform(get("/api/me/wins/7/coupon").cookie(access)).andExpect(status().isOk());
		mvc.perform(get("/api/giveaways/5/coupons").cookie(access)).andExpect(status().isOk());
		for (var change : couponChanges()) {
			mvc.perform(change.cookie(access, csrf).header(CsrfCookie.HEADER, csrf.getValue()))
				.andExpect(status().is2xxSuccessful());
		}
		verify(coupons).delete(42, 11);
	}

	@Test
	void servesOnlyTheVerifiedUsersJoinedRooms() throws Exception {
		var issued = jwtIssuer.issueCookie(42);
		var access = new Cookie(issued.getName(), issued.getValue());
		when(participation.findJoinedRooms(42)).thenReturn(List.of(
			new JoinedRoom(17, "행사", "ENDED", Role.PARTICIPANT, OffsetDateTime.parse("2026-12-21T01:02:03Z"))));

		mvc.perform(get("/api/me/events")).andExpect(status().isUnauthorized());
		mvc.perform(head("/api/me/events")).andExpect(status().isUnauthorized());
		mvc.perform(get("/api/me/events").cookie(access)).andExpect(status().isOk())
			.andExpect(jsonPath("$[0].id").value(17))
			.andExpect(jsonPath("$[0].myRole").value("PARTICIPANT"))
			.andExpect(jsonPath("$[0].joinedAt").value("2026-12-21T01:02:03Z"));
		verify(participation).findJoinedRooms(42);
	}

	@Test
	void servesOnlyTheVerifiedUsersNotifications() throws Exception {
		var issued = jwtIssuer.issueCookie(42);
		var access = new Cookie(issued.getName(), issued.getValue());
		when(notificationRows.findMine(42, null, 21)).thenReturn(List.of(new NotificationRow(9, "ANSWER_STARTED", 3,
			"{\"eventId\": 3}", OffsetDateTime.parse("2026-12-21T01:02:03Z"))));

		mvc.perform(get("/api/me/notifications")).andExpect(status().isUnauthorized());
		mvc.perform(get("/api/me/notifications").cookie(access)).andExpect(status().isOk())
			.andExpect(jsonPath("$.items[0].id").value(9))
			.andExpect(jsonPath("$.items[0].eventId").value(3))
			.andExpect(jsonPath("$.items[0].payload.eventId").value(3))
			.andExpect(jsonPath("$.items[0].createdAt").value("2026-12-21T01:02:03Z"))
			.andExpect(jsonPath("$.nextBefore").doesNotExist());
		verify(notificationRows).findMine(42, null, 21);
	}

	@Test
	void rejectsCouponRequestsWithoutLoginOrCsrfBeforeTheServicesRun() throws Exception {
		var issued = jwtIssuer.issueCookie(42);
		var access = new Cookie(issued.getName(), issued.getValue());
		for (String path : List.of("/api/me/wins", "/api/me/wins/7/coupon", "/api/giveaways/5/coupons")) {
			mvc.perform(get(path)).andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
			mvc.perform(get(path).cookie(new Cookie(issued.getName(), "invalid")))
				.andExpect(status().isUnauthorized());
		}
		for (var change : couponChanges()) {
			mvc.perform(change).andExpect(status().isUnauthorized());
		}
		for (var change : couponChanges()) {
			mvc.perform(change.cookie(access)).andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("FORBIDDEN"));
		}
		verifyNoInteractions(coupons, winnerCoupons);
	}

	private static List<AbstractMockHttpServletRequestBuilder<?>> couponChanges() {
		return List.<AbstractMockHttpServletRequestBuilder<?>>of(
			multipart("/api/giveaways/5/coupons")
				.file(new MockMultipartFile("files", "a.png", "image/png", new byte[] {1}))
				.param("codes", "CODE-A"),
			post("/api/me/wins/7/claim"),
			delete("/api/coupons/11"));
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
		when(rooms.lockActiveHost(42L)).thenReturn(true);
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

	@Test
	void protectsBothAnswerActionsWithJwtAndCsrf() throws Exception {
		var issued = jwtIssuer.issueCookie(42);
		var access = new Cookie(issued.getName(), issued.getValue());
		for (String action : List.of("answer-start", "answer-end")) {
			String path = "/api/question-groups/21/" + action;
			mvc.perform(post(path)).andExpect(status().isUnauthorized());
			mvc.perform(post(path).cookie(access)).andExpect(status().isForbidden());
			mvc.perform(post(path).cookie(access, new Cookie(CsrfCookie.NAME, "token"))
				.header(CsrfCookie.HEADER, "invalid")).andExpect(status().isForbidden());
		}
		verifyNoInteractions(answers);
	}

	@Test
	void usesOnlyTheAuthenticatedHostWhenStartingAndEndingAnAnswer() throws Exception {
		var issued = jwtIssuer.issueCookie(42);
		var access = new Cookie(issued.getName(), issued.getValue());
		var response = mvc.perform(get("/api/csrf").cookie(access)).andReturn().getResponse();
		var csrf = MockCookie.parse(response.getHeader(HttpHeaders.SET_COOKIE));
		var now = OffsetDateTime.now();
		when(answers.start(21, 42)).thenReturn(new Answer("ANSWERING", now, null));
		when(answers.end(21, 42)).thenReturn(new Answer("ANSWERED", now, now.plusMinutes(2)));

		mvc.perform(post("/api/question-groups/21/answer-start").param("userId", "99").cookie(access, csrf)
			.header(CsrfCookie.HEADER, csrf.getValue()))
			.andExpect(status().isOk()).andExpect(jsonPath("$.groupId").value(21))
			.andExpect(jsonPath("$.answerSessionId").doesNotExist()).andExpect(jsonPath("$.status").value("ANSWERING"))
			.andExpect(jsonPath("$.startedAt").exists()).andExpect(jsonPath("$.endedAt").isEmpty());
		mvc.perform(post("/api/question-groups/21/answer-end").cookie(access, csrf)
			.header(CsrfCookie.HEADER, csrf.getValue()))
			.andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ANSWERED"))
			.andExpect(jsonPath("$.answerSessionId").doesNotExist()).andExpect(jsonPath("$.endedAt").exists());
	}

	@Test
	void protectsUnassignedQuestionsOnGetAndHead() throws Exception {
		for (String view : List.of("unverified", "ungrouped")) {
			String path = "/api/events/17/questions/" + view;
			mvc.perform(get(path)).andExpect(status().isUnauthorized());
			mvc.perform(head(path)).andExpect(status().isUnauthorized());
		}
		verifyNoInteractions(unassigned);
	}

	@Test
	void separatesClassificationAndEmbeddingStatesForTheVerifiedHost() throws Exception {
		var issued = jwtIssuer.issueCookie(42);
		var access = new Cookie(issued.getName(), issued.getValue());
		var askedAt = java.time.OffsetDateTime.now();
		when(unassigned.findForHost(17, 42, List.of("UNVERIFIED", "CANDIDATE")))
			.thenReturn(Optional.of(new EventQuestions(true, List.of(new Item(1, "판별", "UNVERIFIED", askedAt)))));
		when(unassigned.findForHost(17, 42, List.of("PENDING_EMBED", "FAILED")))
			.thenReturn(Optional.of(new EventQuestions(true, List.of(new Item(2, "임베딩", "FAILED", askedAt)))));
		mvc.perform(get("/api/events/17/questions/unverified").param("userId", "99").cookie(access))
			.andExpect(status().isOk()).andExpect(jsonPath("$[0].stage").value("UNVERIFIED"))
			.andExpect(jsonPath("$[0].questionId").value(1)).andExpect(jsonPath("$[0].text").value("판별"))
			.andExpect(jsonPath("$[0].askedAt").exists()).andExpect(jsonPath("$[0].userId").doesNotExist());
		mvc.perform(get("/api/events/17/questions/ungrouped").cookie(access))
			.andExpect(status().isOk()).andExpect(jsonPath("$[0].stage").value("FAILED"));
	}

	@Test
	void readsQuestionGroupsWithTheVerifiedUserAndRequestedStatuses() throws Exception {
		var issued = jwtIssuer.issueCookie(42);
		var access = new Cookie(issued.getName(), issued.getValue());
		when(questionGroups.findForHost(17, 42, List.of("OPEN", "ANSWERING")))
			.thenReturn(Optional.of(new EventQuestionGroups(true,
				List.of(new QuestionGroup(123, "언제 시작하나요?", 2, "OPEN", 3)))));
		when(questionGroups.findForHost(17, 42, List.of("OPEN", "ANSWERED")))
			.thenReturn(Optional.of(new EventQuestionGroups(true,
				List.of(new QuestionGroup(124, "답변한 질문", 1, "ANSWERED", 1)))));

		mvc.perform(get("/api/events/17/question-groups").param("userId", "99").cookie(access))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$[0].groupId").value(123))
			.andExpect(jsonPath("$[0].representativeText").value("언제 시작하나요?"))
			.andExpect(jsonPath("$[0].askerCount").value(2))
			.andExpect(jsonPath("$[0].status").value("OPEN"))
			.andExpect(jsonPath("$[0].questionCount").value(3));
		mvc.perform(get("/api/events/17/question-groups").param("status", "OPEN,ANSWERED").cookie(access))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$[0].groupId").value(124));
		mvc.perform(head("/api/events/17/question-groups").cookie(access))
			.andExpect(status().isOk());
	}

	@Test
	void rejectsMissingAuthenticationAndInvalidQuestionGroupFiltersBeforeReadingGroups() throws Exception {
		var issued = jwtIssuer.issueCookie(42);
		var access = new Cookie(issued.getName(), issued.getValue());

		mvc.perform(get("/api/events/17/question-groups").param("status", "UNKNOWN"))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
		mvc.perform(head("/api/events/17/question-groups"))
			.andExpect(status().isUnauthorized());
		mvc.perform(get("/api/events/17/question-groups").param("status", "UNKNOWN").cookie(access))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
		mvc.perform(get("/api/events/17/question-groups").param("status", "OPEN,").cookie(access))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
		verifyNoInteractions(questionGroups);
	}

	@Test
	void distinguishesForbiddenQuestionGroupsFromAMissingEvent() throws Exception {
		var issued = jwtIssuer.issueCookie(42);
		var access = new Cookie(issued.getName(), issued.getValue());
		when(questionGroups.findForHost(17, 42, List.of("OPEN", "ANSWERING")))
			.thenReturn(Optional.of(new EventQuestionGroups(false, List.of())));
		when(questionGroups.findForHost(18, 42, List.of("OPEN", "ANSWERING"))).thenReturn(Optional.empty());

		mvc.perform(get("/api/events/17/question-groups").cookie(access))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("FORBIDDEN"));
		mvc.perform(get("/api/events/18/question-groups").cookie(access))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("NOT_FOUND"));
	}

	@Test
	void readsOnlyTheAuthenticatedMembersQuestionsForTheRequestedEvent() throws Exception {
		var issued = jwtIssuer.issueCookie(42);
		var access = new Cookie(issued.getName(), issued.getValue());
		var item = new MyQuestionRepository.Item(7, "내 질문", 5L, "대표 질문", "ANSWERING", java.time.OffsetDateTime.now());
		when(myQuestions.findForMember(17, 42))
			.thenReturn(Optional.of(new MyQuestionRepository.EventQuestions(true, List.of(item))));
		mvc.perform(get("/api/me/questions").param("eventId", "17").param("userId", "99").cookie(access))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$[0].questionId").value(7)).andExpect(jsonPath("$[0].text").value("내 질문"))
			.andExpect(jsonPath("$[0].groupId").value(5)).andExpect(jsonPath("$[0].groupStatus").value("ANSWERING"))
			.andExpect(jsonPath("$[0].representativeText").value("대표 질문"))
			.andExpect(jsonPath("$[0].askedAt").exists()).andExpect(jsonPath("$[0].userId").doesNotExist());
	}

	@Test
	void authenticatesBeforeValidatingTheRequiredEventId() throws Exception {
		var issued = jwtIssuer.issueCookie(42);
		var access = new Cookie(issued.getName(), issued.getValue());
		mvc.perform(get("/api/me/questions")).andExpect(status().isUnauthorized());
		mvc.perform(head("/api/me/questions").param("eventId", "17")).andExpect(status().isUnauthorized());
		mvc.perform(get("/api/me/questions").cookie(access)).andExpect(status().isBadRequest());
		mvc.perform(get("/api/me/questions").param("eventId", "invalid").cookie(access))
			.andExpect(status().isBadRequest());
		verifyNoInteractions(myQuestions);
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
