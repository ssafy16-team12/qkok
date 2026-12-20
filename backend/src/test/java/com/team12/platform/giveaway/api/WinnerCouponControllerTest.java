package com.team12.platform.giveaway.api;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URI;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.team12.platform.common.exception.ApiExceptionHandler;
import com.team12.platform.giveaway.repository.GiveawayWinnerRepository.WinSummary;
import com.team12.platform.giveaway.service.GiveawayErrors;
import com.team12.platform.giveaway.service.WinnerCouponService;
import com.team12.platform.giveaway.service.WinnerCouponService.ClaimedWin;
import com.team12.platform.giveaway.service.WinnerCouponService.OpenedCoupon;

class WinnerCouponControllerTest {
	private static final String CLAIM = "/api/me/wins/7/claim";
	private static final String COUPON = "/api/me/wins/7/coupon";

	private final WinnerCouponService service = mock(WinnerCouponService.class);
	private MockMvc mvc;

	@BeforeEach
	void setUp() {
		mvc = MockMvcBuilders.standaloneSetup(new WinnerCouponController(service))
			.setControllerAdvice(new ApiExceptionHandler())
			.build();
	}

	@Test
	void listsOwnWinsWithOptionalEventFilter() throws Exception {
		var win = new WinSummary(7, "큐콕 행사", "커피", 1, "ASSIGNED", Instant.parse("2027-01-31T14:59:59Z"));
		when(service.findWins(42, null)).thenReturn(List.of(win));
		when(service.findWins(42, 3L)).thenReturn(List.of());

		mvc.perform(get("/api/me/wins").principal(() -> "42"))
			.andExpect(status().isOk())
			.andExpect(content().json("""
				[{"winnerId":7,"eventTitle":"큐콕 행사","prizeName":"커피","winRank":1,"status":"ASSIGNED",
				"couponExpiresAt":"2027-01-31T14:59:59Z"}]
				""", JsonCompareMode.STRICT));
		mvc.perform(get("/api/me/wins").param("eventId", "3").principal(() -> "42"))
			.andExpect(status().isOk())
			.andExpect(content().json("[]", JsonCompareMode.STRICT));
	}

	@Test
	void rejectsNonNumericEventFilter() throws Exception {
		mvc.perform(get("/api/me/wins").param("eventId", "abc").principal(() -> "42"))
			.andExpect(status().isBadRequest())
			.andExpect(content().json("""
				{"code":"VALIDATION_FAILED"}
				"""));
		verifyNoInteractions(service);
	}

	@Test
	void opensOwnCouponWithoutCaching() throws Exception {
		when(service.openCoupon(42, 7)).thenReturn(new OpenedCoupon(
			URI.create("https://bucket.example/key?X-Amz-Signature=abc"), Instant.parse("2027-01-31T14:59:59Z")));

		mvc.perform(get(COUPON).principal(() -> "42"))
			.andExpect(status().isOk())
			.andExpect(header().string("Cache-Control", "no-store"))
			.andExpect(content().json("""
				{"imageUrl":"https://bucket.example/key?X-Amz-Signature=abc","expiresAt":"2027-01-31T14:59:59Z"}
				""", JsonCompareMode.STRICT));
	}

	@Test
	void hidesCouponOfOtherUsers() throws Exception {
		when(service.openCoupon(anyLong(), anyLong())).thenThrow(GiveawayErrors.notFound());

		mvc.perform(get(COUPON).principal(() -> "42"))
			.andExpect(status().isNotFound())
			.andExpect(content().json("""
				{"code":"NOT_FOUND","message":"요청한 대상을 찾을 수 없습니다."}
				""", JsonCompareMode.STRICT));
	}

	@Test
	void returnsClaimedWin() throws Exception {
		when(service.claim(42, 7)).thenReturn(new ClaimedWin(7, "CLAIMED", Instant.parse("2026-12-11T01:02:03.456Z")));

		mvc.perform(post(CLAIM).principal(() -> "42"))
			.andExpect(status().isOk())
			.andExpect(content().json("""
				{"winnerId":7,"status":"CLAIMED","claimedAt":"2026-12-11T01:02:03.456Z"}
				""", JsonCompareMode.STRICT));
	}

	@Test
	void hidesWinsOfOtherUsersOnClaim() throws Exception {
		when(service.claim(anyLong(), anyLong())).thenThrow(GiveawayErrors.notFound());

		mvc.perform(post(CLAIM).principal(() -> "42"))
			.andExpect(status().isNotFound());
	}

	@Test
	void rejectsRequestsWithoutAuthenticatedUser() throws Exception {
		for (var request : List.of(get("/api/me/wins"), get(COUPON), post(CLAIM))) {
			mvc.perform(request)
				.andExpect(status().isUnauthorized())
				.andExpect(content().json("""
					{"code":"UNAUTHENTICATED","message":"로그인이 필요합니다."}
					""", JsonCompareMode.STRICT));
		}
		mvc.perform(post(CLAIM).principal(() -> "anonymous"))
			.andExpect(status().isUnauthorized());
		verifyNoInteractions(service);
	}

	@Test
	void rejectsNonNumericWinnerId() throws Exception {
		mvc.perform(post("/api/me/wins/abc/claim").principal(() -> "42"))
			.andExpect(status().isBadRequest());
		mvc.perform(get("/api/me/wins/abc/coupon").principal(() -> "42"))
			.andExpect(status().isBadRequest());
		verifyNoInteractions(service);
	}
}
