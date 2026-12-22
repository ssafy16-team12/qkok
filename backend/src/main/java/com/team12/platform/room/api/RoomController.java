package com.team12.platform.room.api;

import java.security.Principal;
import java.util.List;
import java.util.OptionalLong;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import com.team12.platform.common.exception.ApiErrorResponse;
import com.team12.platform.common.exception.ApiException;
import com.team12.platform.room.service.InvalidRoomTitleException;
import com.team12.platform.room.service.RoomCreationService;
import com.team12.platform.room.service.RoomLookupService;
import com.team12.platform.room.service.RoomParticipationException;
import com.team12.platform.room.service.RoomParticipationService;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@Profile("api")
@RestController
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class RoomController {
	private final RoomCreationService roomCreationService;
	private final RoomLookupService roomLookupService;
	private final RoomParticipationService roomParticipationService;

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
		long hostId = requireUserId(principal);
		try {
			var room = roomCreationService.create(hostId, request.title());
			return new CreateRoomResponse(room.id(), room.joinCode());
		} catch (InvalidRoomTitleException exception) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "title 필드는 1자 이상 200자 이하여야 합니다.");
		}
	}

	@PostMapping("/api/events/{id}/join")
	public RoomParticipationResponse join(
		@PathVariable("id")
		long roomId, Principal principal) {
		return RoomParticipationResponse.from(roomParticipationService.join(roomId, requireUserId(principal)));
	}

	@GetMapping("/api/events/{id}")
	public RoomParticipationResponse findJoinedRoom(
		@PathVariable("id")
		long roomId, Principal principal) {
		return RoomParticipationResponse
			.from(roomParticipationService.findJoinedRoom(roomId, requireUserId(principal)));
	}

	@GetMapping("/api/me/events")
	public List<JoinedRoomResponse> findMyRooms(Principal principal) {
		return roomParticipationService.findJoinedRooms(requireUserId(principal))
			.stream()
			.map(JoinedRoomResponse::from)
			.toList();
	}

	@ExceptionHandler(RoomParticipationException.class)
	ResponseEntity<ApiErrorResponse> handleParticipationError(RoomParticipationException exception) {
		return switch (exception.reason()) {
			case ROOM_NOT_FOUND -> ResponseEntity.status(HttpStatus.NOT_FOUND)
				.body(new ApiErrorResponse("NOT_FOUND", "요청한 대상을 찾을 수 없습니다."));
			case NOT_JOINED -> ResponseEntity.status(HttpStatus.FORBIDDEN)
				.body(new ApiErrorResponse("NOT_JOINED", "행사에 먼저 입장해 주세요."));
			case ROOM_ENDED -> ResponseEntity.status(HttpStatus.CONFLICT)
				.body(new ApiErrorResponse("INVALID_STATE", "종료된 행사에는 입장할 수 없습니다."));
		};
	}

	private long requireUserId(Principal principal) {
		return authenticatedUserId(principal).orElseThrow(
			() -> new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "로그인이 필요합니다."));
	}

	private OptionalLong authenticatedUserId(Principal principal) {
		return RoomApiPrincipal.userId(principal);
	}
}
