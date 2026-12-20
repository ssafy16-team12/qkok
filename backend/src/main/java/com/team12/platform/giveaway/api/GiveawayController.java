package com.team12.platform.giveaway.api;

import java.security.Principal;
import java.util.List;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.team12.platform.giveaway.service.GiveawayService;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * 경품 생성(PRIZE-01·03), 선착순 시작(PRIZE-02), 랜덤 마감(PRIZE-08), 경품 카드 조회(PRIZE-04).
 */
@Profile("api")
@RestController
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class GiveawayController {
	private final GiveawayService giveawayService;

	@PostMapping("/api/events/{id}/giveaways")
	@ResponseStatus(HttpStatus.CREATED)
	public PrepareGiveawayResponse prepare(Principal principal,
		@PathVariable("id")
		long roomId,
		@RequestBody
		PrepareGiveawayRequest request) {
		long userId = GiveawayApiPrincipal.userId(principal);
		var prepared = giveawayService.prepare(userId, roomId, request.type(), request.prizeName(),
			request.capacity());
		return new PrepareGiveawayResponse(prepared.id(), prepared.status());
	}

	@PostMapping("/api/giveaways/{id}/start")
	public StartGiveawayResponse start(Principal principal,
		@PathVariable("id")
		long giveawayId) {
		var started = giveawayService.start(GiveawayApiPrincipal.userId(principal), giveawayId);
		return new StartGiveawayResponse(started.id(), started.status(), started.opensAt());
	}

	@PostMapping("/api/giveaways/{id}/close")
	public CloseGiveawayResponse close(Principal principal,
		@PathVariable("id")
		long giveawayId) {
		var closed = giveawayService.close(GiveawayApiPrincipal.userId(principal), giveawayId);
		return new CloseGiveawayResponse(closed.id(), closed.status(), closed.cutoffSeq());
	}

	@GetMapping("/api/events/{id}/giveaways")
	public List<GiveawayCardResponse> findCards(Principal principal,
		@PathVariable("id")
		long roomId) {
		return giveawayService.findCards(GiveawayApiPrincipal.userId(principal), roomId).stream()
			.map(GiveawayCardResponse::from)
			.toList();
	}
}
