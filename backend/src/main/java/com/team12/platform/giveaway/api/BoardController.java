package com.team12.platform.giveaway.api;

import java.security.Principal;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import com.team12.platform.giveaway.service.BoardService;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * 행사 참여자 현황판(RES-01).
 */
@Profile("api")
@RestController
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class BoardController {
	private final BoardService boards;

	@GetMapping("/api/events/{id}/board")
	public BoardResponse findBoard(Principal principal,
		@PathVariable("id")
		long roomId) {
		return BoardResponse.from(boards.findBoard(GiveawayApiPrincipal.userId(principal), roomId));
	}
}
