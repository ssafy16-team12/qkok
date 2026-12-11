package com.team12.platform.room.api;

import java.security.Principal;
import java.util.Map;
import java.util.OptionalLong;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.team12.platform.common.exception.ApiException;
import com.team12.platform.room.service.InvalidRoomTitleException;
import com.team12.platform.room.service.RoomCreationService;
import com.team12.platform.room.service.RoomCreationService.CreatedRoom;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@Profile("api")
@RestController
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class RoomController {
	private final RoomCreationService roomCreationService;

	@PostMapping("/api/events")
	@ResponseStatus(HttpStatus.CREATED)
	public CreatedRoom create(Principal principal,
		@RequestBody
		CreateRoomRequest request) {
		OptionalLong hostId = authenticatedUserId(principal);
		if (hostId.isEmpty()) {
			throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "로그인이 필요합니다.");
		}
		return roomCreationService.create(hostId.getAsLong(), request.title());
	}

	@ExceptionHandler(InvalidRoomTitleException.class)
	ResponseEntity<Map<String, String>> handleInvalidTitle() {
		return ResponseEntity.badRequest()
			.body(Map.of("code", "VALIDATION_FAILED", "message", "title 필드는 1자 이상 200자 이하여야 합니다."));
	}

	private OptionalLong authenticatedUserId(Principal principal) {
		if (principal == null) {
			return OptionalLong.empty();
		}
		try {
			long userId = Long.parseLong(principal.getName());
			return userId > 0 ? OptionalLong.of(userId) : OptionalLong.empty();
		} catch (NumberFormatException exception) {
			return OptionalLong.empty();
		}
	}
}
