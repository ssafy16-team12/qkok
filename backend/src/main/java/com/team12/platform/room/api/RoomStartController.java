package com.team12.platform.room.api;

import java.security.Principal;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import com.team12.platform.common.exception.ApiErrorResponse;
import com.team12.platform.common.exception.ApiException;
import com.team12.platform.room.service.RoomStartException;
import com.team12.platform.room.service.RoomStartService;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@Profile("api")
@RestController
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class RoomStartController {
	private final RoomStartService rooms;

	@PostMapping("/api/events/{id}/start")
	public RoomStartResponse start(
		@PathVariable("id")
		long roomId, Principal principal) {
		long userId = RoomApiPrincipal.userId(principal).orElseThrow(
			() -> new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "로그인이 필요합니다."));
		return RoomStartResponse.from(rooms.start(roomId, userId));
	}

	@ExceptionHandler(RoomStartException.class)
	ResponseEntity<ApiErrorResponse> handleStartError(RoomStartException exception) {
		return switch (exception.reason()) {
			case ROOM_NOT_FOUND -> ResponseEntity.status(HttpStatus.NOT_FOUND)
				.body(new ApiErrorResponse("NOT_FOUND", "요청한 대상을 찾을 수 없습니다."));
			case NOT_HOST -> ResponseEntity.status(HttpStatus.FORBIDDEN)
				.body(new ApiErrorResponse("FORBIDDEN", "행사 호스트만 시작할 수 있습니다."));
			case ROOM_ENDED -> ResponseEntity.status(HttpStatus.CONFLICT)
				.body(new ApiErrorResponse("INVALID_STATE", "종료된 행사는 시작할 수 없습니다."));
		};
	}
}
