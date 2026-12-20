package com.team12.platform.auth.service;

import java.util.concurrent.TimeUnit;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.team12.platform.common.exception.ApiException;
import com.team12.platform.common.security.JwtChatConnections;
import com.team12.platform.common.security.JwtPrincipal;
import com.team12.platform.common.security.JwtRevocations;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@Service
@Profile("api")
@ConditionalOnProperty(prefix = "qkok.auth.google", name = "enabled", havingValue = "true")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class LogoutService {
	private static final long CLOSE_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(2);
	private final JwtRevocations revocations;
	private final JwtChatConnections connections;

	public void logout(JwtPrincipal principal) {
		try {
			revocations.revoke(principal);
			if (connections.allClosed(principal)) {
				return;
			}
			connections.requestClosure(principal);
			long start = System.nanoTime();
			while (!connections.allClosed(principal)) {
				if (System.nanoTime() - start >= CLOSE_TIMEOUT_NANOS) {
					throw unavailable();
				}
				Thread.sleep(50);
			}
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw unavailable();
		} catch (DataAccessException | IllegalStateException ex) {
			throw unavailable();
		}
	}

	private ApiException unavailable() {
		return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "LOGOUT_UNAVAILABLE",
			"로그아웃 완료를 확인하지 못했습니다. 같은 요청을 다시 보내 주세요.");
	}
}
