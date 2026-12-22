package com.team12.platform.auth.api;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.DelegatingFilterProxyRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.config.oauth2.client.CommonOAuth2Provider;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.security.web.authentication.session.NullAuthenticatedSessionStrategy;
import org.springframework.security.web.context.NullSecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;

import com.team12.platform.auth.service.AuthAccountService;
import com.team12.platform.common.exception.ApiErrorResponse;
import com.team12.platform.common.exception.ApiException;
import com.team12.platform.common.security.CsrfCookie;
import com.team12.platform.common.security.JwtCookieAuthenticator;
import com.team12.platform.common.security.ServiceJwtIssuer;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
@Profile("api")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(prefix = "qkok.auth.google", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(GoogleLoginSettings.class)
@EnableWebSecurity
class GoogleLoginConfiguration {
	private static final String LOGIN_FAILURE_PATH = "/?login=failed";
	private static final String UNVERIFIED_PATH = "/api/events/{id}/questions/unverified";
	private static final String UNGROUPED_PATH = "/api/events/{id}/questions/ungrouped";
	private static final String QUESTION_GROUPS_PATH = "/api/events/{id}/question-groups";
	private static final String COUPONS_PATH = "/api/giveaways/{id}/coupons";
	private static final String MY_WINS_PATH = "/api/me/wins";
	private static final String MY_WIN_COUPON_PATH = "/api/me/wins/{winnerId}/coupon";
	private static final PathPatternRequestMatcher.Builder ROUTES = PathPatternRequestMatcher.withDefaults();

	@Bean
	DelegatingFilterProxyRegistrationBean googleSecurityFilters() {
		var registration = new DelegatingFilterProxyRegistrationBean("springSecurityFilterChain");
		registration.setOrder(-100);
		return registration;
	}

	@Bean
	ClientRegistrationRepository googleClientRegistration(GoogleLoginSettings settings) {
		var google = CommonOAuth2Provider.GOOGLE.getBuilder("google")
			.clientId(settings.clientId())
			.clientSecret(settings.clientSecret())
			.redirectUri(settings.callbackUri().toString())
			.issuerUri("https://accounts.google.com")
			.scope("openid", "profile")
			.build();
		return new InMemoryClientRegistrationRepository(google);
	}

	@Bean
	SecurityFilterChain googleLogin(HttpSecurity http, ClientRegistrationRepository registrations,
		AuthAccountService accounts, ServiceJwtIssuer issuer) throws Exception {
		return http
			.securityMatcher(new OrRequestMatcher(ROUTES.matcher(HttpMethod.GET, GoogleLoginSettings.LOGIN_PATH),
				ROUTES.matcher(HttpMethod.GET, GoogleLoginSettings.CALLBACK_PATH)))
			.authorizeHttpRequests(routes -> routes.anyRequest().permitAll())
			.securityContext(context -> context.securityContextRepository(new NullSecurityContextRepository()))
			.requestCache(AbstractHttpConfigurer::disable)
			.oauth2Login(login -> login.clientRegistrationRepository(registrations)
				.authorizedClientRepository(new CallbackOnlyGoogleClient())
				.successHandler(loginSuccess(accounts, issuer))
				.failureHandler((request, response, exception) -> loginFailed(request, response)))
			.build();
	}

	@Bean
	SecurityFilterChain authenticatedRest(HttpSecurity http, JwtCookieAuthenticator authenticator,
		JsonMapper jsonMapper) throws Exception {
		AuthenticationEntryPoint authenticationFailure = (request, response, exception) -> writeError(response,
			jsonMapper,
			exception instanceof AuthenticationServiceException ? AuthErrors.unavailable()
				: AuthErrors.unauthenticated());
		AccessDeniedHandler denied = (request, response, exception) -> writeError(response, jsonMapper,
			AuthErrors.forbidden());
		var csrf = new CookieCsrfTokenRepository();
		csrf.setCookieName(CsrfCookie.NAME);
		csrf.setHeaderName(CsrfCookie.HEADER);
		csrf.setCookieCustomizer(cookie -> cookie.path("/").secure(true).httpOnly(true).sameSite("Lax"));
		var logout = ROUTES.matcher(HttpMethod.POST, "/api/logout");
		// 탈퇴도 연결 종료 확인에 실패하면 이미 폐기된 JWT로 재시도한다. 폐기된 JWT의 탈퇴 여부는 WithdrawalService가 막는다.
		var withdraw = ROUTES.matcher(HttpMethod.DELETE, "/api/me");
		return http
			.securityMatcher(new OrRequestMatcher(logout, withdraw, ROUTES.matcher(HttpMethod.GET, "/api/me"),
				ROUTES.matcher(HttpMethod.PATCH, "/api/me"),
				ROUTES.matcher(HttpMethod.GET, "/api/me/questions"),
				ROUTES.matcher(HttpMethod.HEAD, "/api/me/questions"),
				ROUTES.matcher(HttpMethod.GET, "/api/me/events"),
				ROUTES.matcher(HttpMethod.HEAD, "/api/me/events"),
				ROUTES.matcher(HttpMethod.GET, "/api/csrf"),
				ROUTES.matcher(HttpMethod.GET, "/api/events/{id}"),
				ROUTES.matcher(HttpMethod.HEAD, "/api/events/{id}"),
				ROUTES.matcher(HttpMethod.POST, "/api/events/{id}/join"),
				ROUTES.matcher(HttpMethod.POST, "/api/events/{id}/start"),
				ROUTES.matcher(HttpMethod.POST, "/api/events/{id}/end"),
				ROUTES.matcher(HttpMethod.POST, "/api/events"),
				ROUTES.matcher(HttpMethod.POST, "/api/question-groups/{id}/answer-start"),
				ROUTES.matcher(HttpMethod.POST, "/api/question-groups/{id}/answer-end"),
				ROUTES.matcher(HttpMethod.POST, "/api/question-groups/{id}/answer-drafts"),
				ROUTES.matcher(HttpMethod.GET, UNVERIFIED_PATH),
				ROUTES.matcher(HttpMethod.HEAD, UNVERIFIED_PATH),
				ROUTES.matcher(HttpMethod.GET, UNGROUPED_PATH),
				ROUTES.matcher(HttpMethod.HEAD, UNGROUPED_PATH),
				ROUTES.matcher(HttpMethod.GET, QUESTION_GROUPS_PATH),
				ROUTES.matcher(HttpMethod.HEAD, QUESTION_GROUPS_PATH),
				ROUTES.matcher(HttpMethod.POST, "/api/events/{id}/giveaways"),
				ROUTES.matcher(HttpMethod.GET, "/api/events/{id}/giveaways"),
				ROUTES.matcher(HttpMethod.HEAD, "/api/events/{id}/giveaways"),
				ROUTES.matcher(HttpMethod.POST, "/api/giveaways/{id}/start"),
				ROUTES.matcher(HttpMethod.POST, "/api/giveaways/{id}/close"),
				ROUTES.matcher(HttpMethod.GET, "/api/events/{id}/board"),
				ROUTES.matcher(HttpMethod.HEAD, "/api/events/{id}/board"),
				ROUTES.matcher(HttpMethod.POST, COUPONS_PATH),
				ROUTES.matcher(HttpMethod.GET, COUPONS_PATH),
				ROUTES.matcher(HttpMethod.HEAD, COUPONS_PATH),
				ROUTES.matcher(HttpMethod.DELETE, "/api/coupons/{id}"),
				ROUTES.matcher(HttpMethod.GET, MY_WINS_PATH),
				ROUTES.matcher(HttpMethod.HEAD, MY_WINS_PATH),
				ROUTES.matcher(HttpMethod.GET, MY_WIN_COUPON_PATH),
				ROUTES.matcher(HttpMethod.HEAD, MY_WIN_COUPON_PATH),
				ROUTES.matcher(HttpMethod.POST, "/api/me/wins/{winnerId}/claim"),
				ROUTES.matcher(HttpMethod.GET, "/api/me/notifications"),
				ROUTES.matcher(HttpMethod.HEAD, "/api/me/notifications"),
				ROUTES.matcher(HttpMethod.POST, "/api/push/subscriptions")))
			.authorizeHttpRequests(routes -> routes.anyRequest().authenticated())
			.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.requestCache(AbstractHttpConfigurer::disable)
			.exceptionHandling(
				errors -> errors.authenticationEntryPoint(authenticationFailure).accessDeniedHandler(denied))
			.csrf(protection -> protection.csrfTokenRepository(csrf)
				// 매 요청의 JWT 복원이 새 로그인이 되어 CSRF 쿠키를 지우면 로그아웃을 재시도할 수 없다.
				.sessionAuthenticationStrategy(new NullAuthenticatedSessionStrategy())
				.csrfTokenRequestHandler(new HeaderOnlyCsrfTokenHandler()))
			.addFilterBefore(new JwtCookieAuthenticationFilter(authenticator, authenticationFailure,
				new OrRequestMatcher(logout, withdraw)),
				CsrfFilter.class)
			.build();
	}

	private static void writeError(HttpServletResponse response, JsonMapper jsonMapper, ApiException error)
		throws IOException {
		response.setStatus(error.status().value());
		response.setContentType(MediaType.APPLICATION_JSON_VALUE);
		response.setCharacterEncoding(StandardCharsets.UTF_8.name());
		jsonMapper.writeValue(response.getWriter(), new ApiErrorResponse(error.code(), error.getMessage()));
	}

	private static final class HeaderOnlyCsrfTokenHandler extends CsrfTokenRequestAttributeHandler {
		@Override
		@Nullable
		public String resolveCsrfTokenValue(HttpServletRequest request, CsrfToken token) {
			var values = Collections.list(request.getHeaders(token.getHeaderName()));
			return values.size() == 1 ? values.getFirst() : null;
		}
	}

	private AuthenticationSuccessHandler loginSuccess(AuthAccountService accounts, ServiceJwtIssuer issuer) {
		return (request, response, authentication) -> {
			if (!(authentication.getPrincipal() instanceof OidcUser google)) {
				loginFailed(request, response);
				return;
			}
			long userId = accounts.signInWithGoogle(google.getSubject(), google.getFullName());
			var session = request.getSession(false);
			if (session != null) {
				session.invalidate();
			}
			response.addHeader(HttpHeaders.SET_COOKIE, issuer.issueCookie(userId).toString());
			response.sendRedirect(request.getContextPath() + "/");
		};
	}

	private static void loginFailed(HttpServletRequest request, HttpServletResponse response) throws IOException {
		response.sendRedirect(request.getContextPath() + LOGIN_FAILURE_PATH);
	}

	// Google 토큰은 로그인 콜백에서만 사용합니다.
	private static final class CallbackOnlyGoogleClient implements OAuth2AuthorizedClientRepository {
		@Override
		@Nullable
		public <T extends OAuth2AuthorizedClient> T loadAuthorizedClient(String registrationId,
			Authentication principal,
			HttpServletRequest request) {
			return null;
		}

		@Override
		public void saveAuthorizedClient(OAuth2AuthorizedClient client, Authentication principal,
			HttpServletRequest request, HttpServletResponse response) {
			// 서비스 인증 상태는 JWT 쿠키로 관리합니다.
		}

		@Override
		public void removeAuthorizedClient(String registrationId, Authentication principal, HttpServletRequest request,
			HttpServletResponse response) {
			// Google 토큰의 보관 범위는 현재 콜백입니다.
		}
	}
}
