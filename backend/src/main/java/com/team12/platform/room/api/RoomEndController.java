package com.team12.platform.room.api;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import com.team12.platform.common.security.JwtPrincipal;
import com.team12.platform.room.service.RoomEndService;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@RestController
@Profile("api")
@ConditionalOnProperty(prefix = "qkok.auth.google", name = "enabled", havingValue = "true")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class RoomEndController {
	private final RoomEndService rooms;

	@PostMapping("/api/events/{id}/end")
	RoomEndResponse end(
		@PathVariable("id")
		long roomId,
		@AuthenticationPrincipal
		JwtPrincipal principal) {
		return RoomEndResponse.from(rooms.end(roomId, principal.userId()));
	}
}
