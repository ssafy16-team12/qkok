package com.team12.platform.room.api;

import java.security.Principal;
import java.util.OptionalLong;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import com.team12.platform.common.exception.ApiException;
import com.team12.platform.room.service.InvalidRoomTitleException;
import com.team12.platform.room.service.RoomCreationService;
import com.team12.platform.room.service.RoomLookupService;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@Profile("api")
@RestController
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class RoomController {
	private final RoomCreationService roomCreationService;
	private final RoomLookupService roomLookupService;

	@GetMapping("/api/events/by-code/{joinCode}")
	public RoomByCodeResponse findByJoinCode(
		@PathVariable("joinCode")
		String joinCode) {
		var room = roomLookupService.findByJoinCode(joinCode)
			.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
		return new RoomByCodeResponse(room.id(), room.title(), room.status());
	}

	@PostMapping("/api/events")
	@ResponseStatus(HttpStatus.CREATED)
	public CreateRoomResponse create(Principal principal,
		@RequestBody
		CreateRoomRequest request) {
		OptionalLong hostId = authenticatedUserId(principal);
		if (hostId.isEmpty()) {
			throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "로그인이 필요합니다.");
		}
		try {
			var room = roomCreationService.create(hostId.getAsLong(), request.title());
			return new CreateRoomResponse(room.id(), room.joinCode());
		} catch (InvalidRoomTitleException exception) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "title 필드는 1자 이상 200자 이하여야 합니다.");
		}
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
