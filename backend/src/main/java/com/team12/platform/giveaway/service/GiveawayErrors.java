package com.team12.platform.giveaway.service;

import org.springframework.http.HttpStatus;

import com.team12.platform.common.exception.ApiException;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 경품·쿠폰 API가 함께 쓰는 오류 응답. 코드와 상태는 SPEC 8.2의 오류 코드 표를 따른다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class GiveawayErrors {

	public static ApiException unauthenticated() {
		return new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "로그인이 필요합니다.");
	}

	public static ApiException notFound() {
		return new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "요청한 대상을 찾을 수 없습니다.");
	}

	public static ApiException notHost() {
		return new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "행사 호스트만 쿠폰을 관리할 수 있습니다.");
	}

	public static ApiException notEventHost() {
		return new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "행사 호스트만 경품을 준비할 수 있습니다.");
	}

	public static ApiException notEventHostFor(String action) {
		return new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "행사 호스트만 경품을 " + action + "할 수 있습니다.");
	}

	public static ApiException notJoined() {
		return new ApiException(HttpStatus.FORBIDDEN, "NOT_JOINED", "행사에 먼저 입장해 주세요.");
	}

	public static ApiException noAvailableCoupon() {
		return new ApiException(HttpStatus.CONFLICT, "NO_AVAILABLE_COUPON", "배정할 수 있는 쿠폰이 없어 시작할 수 없습니다.");
	}

	public static ApiException chatBoundaryUnavailable() {
		return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "CHAT_BOUNDARY_UNAVAILABLE",
			"채팅 접수 경계를 확인하지 못했습니다. 잠시 뒤 다시 요청해 주세요.");
	}

	public static ApiException activeFirstComeExists() {
		return new ApiException(HttpStatus.CONFLICT, "ACTIVE_FIRST_COME_EXISTS", "준비 중이거나 진행 중인 선착순 경품이 이미 있습니다.");
	}

	public static ApiException invalidState(String message) {
		return new ApiException(HttpStatus.CONFLICT, "INVALID_STATE", message);
	}

	public static ApiException firstComeInProgress() {
		return invalidState("진행 중인 선착순 경품의 쿠폰은 추가하거나 삭제할 수 없습니다.");
	}

	public static ApiException validation(String field) {
		return new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", field + " 필드를 확인해 주세요.");
	}

	public static ApiException duplicateCoupon() {
		return new ApiException(HttpStatus.CONFLICT, "DUPLICATE_COUPON", "이미 등록된 쿠폰 코드입니다.");
	}

	public static ApiException fileTooLarge() {
		return new ApiException(HttpStatus.CONTENT_TOO_LARGE, "FILE_TOO_LARGE", "쿠폰 이미지는 5MB 이하만 등록할 수 있습니다.");
	}

	public static ApiException unsupportedImage() {
		return new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE",
			"쿠폰 이미지는 열 수 있는 PNG 또는 JPEG 파일만 등록할 수 있습니다.");
	}
}
