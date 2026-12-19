package com.team12.platform.giveaway.api;

import java.security.Principal;
import java.util.List;

import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.team12.platform.giveaway.service.WinnerCouponService;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * 당첨자 본인의 당첨 조회, 쿠폰 원본 열기, 수령 확인(GIFT-08·09·10).
 */
@Profile("api")
@RestController
@RequestMapping("/api/me/wins")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class WinnerCouponController {
	private final WinnerCouponService winnerCoupons;

	@GetMapping
	public List<WinResponse> findWins(Principal principal,
		@RequestParam(name = "eventId", required = false)
		Long eventId) {
		return winnerCoupons.findWins(GiveawayApiPrincipal.userId(principal), eventId).stream()
			.map(WinResponse::from)
			.toList();
	}

	@GetMapping("/{winnerId}/coupon")
	public ResponseEntity<CouponImageResponse> openCoupon(Principal principal,
		@PathVariable("winnerId")
		long winnerId) {
		var coupon = winnerCoupons.openCoupon(GiveawayApiPrincipal.userId(principal), winnerId);
		// 서명 URL이 브라우저·프록시 캐시에 남지 않게 한다.
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore())
			.body(new CouponImageResponse(coupon.imageUrl(), coupon.expiresAt()));
	}

	@PostMapping("/{winnerId}/claim")
	public CouponClaimResponse claim(Principal principal,
		@PathVariable("winnerId")
		long winnerId) {
		var claimed = winnerCoupons.claim(GiveawayApiPrincipal.userId(principal), winnerId);
		return new CouponClaimResponse(claimed.winnerId(), claimed.status(), claimed.claimedAt());
	}
}
