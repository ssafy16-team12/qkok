package com.team12.platform.giveaway.api;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.team12.platform.common.exception.ApiExceptionHandler;
import com.team12.platform.giveaway.service.BoardService;
import com.team12.platform.giveaway.service.BoardService.Board;
import com.team12.platform.giveaway.service.BoardService.BoardGiveaway;
import com.team12.platform.giveaway.service.BoardService.BoardWinner;
import com.team12.platform.giveaway.service.GiveawayErrors;

class BoardControllerTest {
	private final BoardService service = mock(BoardService.class);
	private MockMvc mvc;

	@BeforeEach
	void setUp() {
		mvc = MockMvcBuilders.standaloneSetup(new BoardController(service))
			.setControllerAdvice(new ApiExceptionHandler())
			.build();
	}

	@Test
	void returnsMaskedBoardWithoutCouponOrUserDetails() throws Exception {
		when(service.findBoard(42, 3)).thenReturn(new Board(List.of(
			new BoardGiveaway(11, "커피", "FIRST_COME", "CLOSED",
				List.of(new BoardWinner("개발***", "DELIVERED", "CLAIMED"))),
			new BoardGiveaway(12, "케이크", "RANDOM", "OPEN", List.of()))));

		mvc.perform(get("/api/events/3/board").principal(() -> "42"))
			.andExpect(status().isOk())
			.andExpect(content().json("""
				{"giveaways":[
				{"giveawayId":11,"prizeName":"커피","type":"FIRST_COME","status":"CLOSED",
				"winners":[{"maskedNickname":"개발***","deliveryStatus":"DELIVERED","claimStatus":"CLAIMED"}]},
				{"giveawayId":12,"prizeName":"케이크","type":"RANDOM","status":"OPEN","winners":[]}]}
				""", JsonCompareMode.STRICT));
	}

	@Test
	void rejectsUsersWhoHaveNotJoined() throws Exception {
		when(service.findBoard(42, 3)).thenThrow(GiveawayErrors.notJoined());

		mvc.perform(get("/api/events/3/board").principal(() -> "42"))
			.andExpect(status().isForbidden())
			.andExpect(content().json("""
				{"code":"NOT_JOINED","message":"행사에 먼저 입장해 주세요."}
				""", JsonCompareMode.STRICT));
	}

	@Test
	void rejectsUnauthenticatedAndMalformedRequests() throws Exception {
		mvc.perform(get("/api/events/3/board")).andExpect(status().isUnauthorized());
		mvc.perform(get("/api/events/abc/board").principal(() -> "42")).andExpect(status().isBadRequest());
		verifyNoInteractions(service);
	}
}
