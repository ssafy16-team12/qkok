package com.team12.platform.giveaway.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.OffsetDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.team12.platform.common.exception.ApiExceptionHandler;
import com.team12.platform.giveaway.service.GiveawayErrors;
import com.team12.platform.giveaway.service.GiveawayService;
import com.team12.platform.giveaway.service.GiveawayService.ClosedGiveaway;
import com.team12.platform.giveaway.service.GiveawayService.GiveawayCardView;
import com.team12.platform.giveaway.service.GiveawayService.PreparedGiveaway;
import com.team12.platform.giveaway.service.GiveawayService.StartedGiveaway;

class GiveawayControllerTest {
	private static final String GIVEAWAYS = "/api/events/3/giveaways";
	private static final String BODY = """
		{"type":"FIRST_COME","prizeName":"커피","capacity":5}
		""";

	private final GiveawayService service = mock(GiveawayService.class);
	private MockMvc mvc;

	@BeforeEach
	void setUp() {
		mvc = MockMvcBuilders.standaloneSetup(new GiveawayController(service))
			.setControllerAdvice(new ApiExceptionHandler())
			.build();
	}

	@Test
	void preparesFirstComeGiveaway() throws Exception {
		when(service.prepare(42, 3, "FIRST_COME", "커피", 5)).thenReturn(new PreparedGiveaway(11, "SCHEDULED"));

		mvc.perform(post(GIVEAWAYS).contentType(MediaType.APPLICATION_JSON).content(BODY).principal(() -> "42"))
			.andExpect(status().isCreated())
			.andExpect(content().json("""
				{"id":11,"status":"SCHEDULED"}
				""", JsonCompareMode.STRICT));
	}

	@Test
	void createsOpenRandomGiveaway() throws Exception {
		when(service.prepare(42, 3, "RANDOM", "추첨", 2)).thenReturn(new PreparedGiveaway(12, "OPEN"));

		mvc.perform(post(GIVEAWAYS).contentType(MediaType.APPLICATION_JSON)
			.content("""
				{"type":"RANDOM","prizeName":"추첨","capacity":2}
				""").principal(() -> "42"))
			.andExpect(status().isCreated())
			.andExpect(content().json("""
				{"id":12,"status":"OPEN"}
				""", JsonCompareMode.STRICT));
	}

	@Test
	void passesServiceErrorsThrough() throws Exception {
		when(service.prepare(anyLong(), anyLong(), any(), any(), any()))
			.thenThrow(GiveawayErrors.activeFirstComeExists());

		mvc.perform(post(GIVEAWAYS).contentType(MediaType.APPLICATION_JSON).content(BODY).principal(() -> "42"))
			.andExpect(status().isConflict())
			.andExpect(content().json("""
				{"code":"ACTIVE_FIRST_COME_EXISTS","message":"준비 중이거나 진행 중인 선착순 경품이 이미 있습니다."}
				""", JsonCompareMode.STRICT));
	}

	@Test
	void rejectsRequestWithoutAuthenticatedUser() throws Exception {
		mvc.perform(post(GIVEAWAYS).contentType(MediaType.APPLICATION_JSON).content(BODY))
			.andExpect(status().isUnauthorized())
			.andExpect(content().json("""
				{"code":"UNAUTHENTICATED","message":"로그인이 필요합니다."}
				""", JsonCompareMode.STRICT));
		verifyNoInteractions(service);
	}

	@Test
	void rejectsMalformedBodyAndEventId() throws Exception {
		mvc.perform(post(GIVEAWAYS).contentType(MediaType.APPLICATION_JSON).content("{").principal(() -> "42"))
			.andExpect(status().isBadRequest())
			.andExpect(content().json("""
				{"code":"VALIDATION_FAILED"}
				"""));
		mvc.perform(post("/api/events/abc/giveaways").contentType(MediaType.APPLICATION_JSON).content(BODY)
			.principal(() -> "42"))
			.andExpect(status().isBadRequest());
		verifyNoInteractions(service);
	}

	@Test
	void startsFirstCome() throws Exception {
		when(service.start(42, 11)).thenReturn(
			new StartedGiveaway(11, "OPEN", OffsetDateTime.parse("2026-12-19T09:00:00.123456Z")));

		mvc.perform(post("/api/giveaways/11/start").principal(() -> "42"))
			.andExpect(status().isOk())
			.andExpect(content().json("""
				{"id":11,"status":"OPEN","opensAt":"2026-12-19T09:00:00.123456Z"}
				""", JsonCompareMode.STRICT));
	}

	@Test
	void closesRandom() throws Exception {
		when(service.close(42, 12)).thenReturn(new ClosedGiveaway(12, "CLOSED", 37L));

		mvc.perform(post("/api/giveaways/12/close").principal(() -> "42"))
			.andExpect(status().isOk())
			.andExpect(content().json("""
				{"id":12,"status":"CLOSED","cutoffSeq":37}
				""", JsonCompareMode.STRICT));
	}

	@Test
	void reportsStartWithoutCoupon() throws Exception {
		when(service.start(42, 11)).thenThrow(GiveawayErrors.noAvailableCoupon());

		mvc.perform(post("/api/giveaways/11/start").principal(() -> "42"))
			.andExpect(status().isConflict())
			.andExpect(content().json("""
				{"code":"NO_AVAILABLE_COUPON"}
				"""));
	}

	@Test
	void listsCards() throws Exception {
		when(service.findCards(42, 3)).thenReturn(List.of(
			new GiveawayCardView(11, "FIRST_COME", "커피", 3, 2, 1, "OPEN", null, null)));

		mvc.perform(get(GIVEAWAYS).principal(() -> "42"))
			.andExpect(status().isOk())
			.andExpect(content().json("""
				[{"id":11,"type":"FIRST_COME","prizeName":"커피","capacity":3,"effectiveCapacity":2,"winnerCount":1,
				"status":"OPEN","availableCoupons":null,"opensAt":null}]
				""", JsonCompareMode.STRICT));
	}

	@Test
	void rejectsLifecycleRequestsWithoutAuthenticatedUser() throws Exception {
		mvc.perform(post("/api/giveaways/11/start")).andExpect(status().isUnauthorized());
		mvc.perform(post("/api/giveaways/11/close")).andExpect(status().isUnauthorized());
		mvc.perform(get(GIVEAWAYS)).andExpect(status().isUnauthorized());
		verifyNoInteractions(service);
	}
}
