package com.team12.platform.auth.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.stereotype.Service;

import com.team12.platform.auth.service.AuthAccountService.Withdrawal;
import com.team12.platform.common.exception.ApiException;
import com.team12.platform.common.security.JwtPrincipal;
import com.team12.platform.common.security.JwtRevocations;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * 회원 탈퇴. 계정 익명화를 먼저 커밋한 뒤 로그아웃과 같은 절차로 현재 JWT를 폐기하고 채팅 연결 종료를 확인한다.
 * 종료 확인에 실패하면 503을 돌려주며, 같은 요청을 다시 보내면 이미 탈퇴한 계정이므로 폐기와 종료 확인만 다시 한다.
 */
@Service
@Profile("api")
@ConditionalOnProperty(prefix = "qkok.auth.google", name = "enabled", havingValue = "true")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class WithdrawalService {
	private final AuthAccountService accounts;
	private final LogoutService logout;
	private final JwtRevocations revocations;

	/**
	 * 요청은 폐기 여부를 빼고 검증한 JWT로 들어온다(로그아웃 재시도와 같은 경로). 폐기된 JWT로는 탈퇴하지 않고, 이미 탈퇴한 계정의
	 * 정리만 다시 한다.
	 *
	 * @throws ActiveHostedEventException 호스트로 있는 행사가 예정·진행 중인 경우
	 */
	public void withdraw(JwtPrincipal principal) {
		if (isActive(principal)) {
			if (accounts.withdraw(principal.userId()) == Withdrawal.NOT_FOUND) {
				throw unauthenticated();
			}
		} else if (accounts.currentUser(principal.userId()).isPresent()) {
			throw unauthenticated();
		}
		logout.logout(principal);
	}

	private boolean isActive(JwtPrincipal principal) {
		try {
			revocations.requireActive(principal);
			return true;
		} catch (BadJwtException ex) {
			return false;
		} catch (DataAccessException | IllegalStateException ex) {
			throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "AUTH_UNAVAILABLE",
				"인증 상태를 확인할 수 없습니다. 잠시 후 다시 시도해 주세요.");
		}
	}

	private static ApiException unauthenticated() {
		return new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "로그인이 필요합니다.");
	}
}
