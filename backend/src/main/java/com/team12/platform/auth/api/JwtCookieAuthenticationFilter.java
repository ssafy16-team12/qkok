package com.team12.platform.auth.api;

import java.io.IOException;
import java.util.List;

import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import com.team12.platform.common.security.JwtCookieAuthenticator;
import com.team12.platform.common.security.JwtPrincipal;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class JwtCookieAuthenticationFilter extends OncePerRequestFilter {
	private final JwtCookieAuthenticator authenticator;
	private final AuthenticationEntryPoint authenticationEntryPoint;
	private final RequestMatcher revocationExempt;

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
		throws ServletException, IOException {
		JwtPrincipal principal;
		try {
			principal = revocationExempt.matches(request) ? authenticator.verifyForLogout(request)
				: authenticator.authenticate(request);
		} catch (AuthenticationServiceException ex) {
			authenticationEntryPoint.commence(request, response, ex);
			return;
		} catch (BadJwtException ex) {
			authenticationEntryPoint.commence(request, response, new BadCredentialsException("로그인 쿠키를 확인해 주세요."));
			return;
		}
		var context = SecurityContextHolder.createEmptyContext();
		context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of()));
		SecurityContextHolder.setContext(context);
		chain.doFilter(request, response);
	}
}
