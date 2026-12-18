package com.team12.platform.room.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.OffsetDateTime;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.team12.platform.common.exception.ApiExceptionHandler;
import com.team12.platform.room.service.RoomStartException;
import com.team12.platform.room.service.RoomStartException.Reason;
import com.team12.platform.room.service.RoomStartService;
import com.team12.platform.room.service.RoomStartService.StartedRoom;

class RoomStartControllerTest {
	private RoomStartService rooms;
	private MockMvc mvc;

	@BeforeEach
	void setUp() {
		rooms = mock(RoomStartService.class);
		mvc = MockMvcBuilders.standaloneSetup(new RoomStartController(rooms))
			.setControllerAdvice(new ApiExceptionHandler())
			.build();
	}

	@Test
	void usesTheAuthenticatedUserAndReturnsTheStartedRoom() throws Exception {
		var startedAt = OffsetDateTime.parse("2026-12-18T06:15:30Z");
		when(rooms.start(7L, 42L)).thenReturn(new StartedRoom(7L, "LIVE", startedAt));

		mvc.perform(post("/api/events/{id}/start", 7).principal(() -> "42").header("X-User-Id", "8"))
			.andExpect(status().isOk())
			.andExpect(content().json("""
				{"id":7,"status":"LIVE","startedAt":"2026-12-18T06:15:30Z"}
				""", JsonCompareMode.STRICT));

		verify(rooms).start(7L, 42L);
	}

	@Test
	void rejectsUnauthenticatedRequestsBeforeStartingAnything() throws Exception {
		mvc.perform(post("/api/events/{id}/start", 7).header("X-User-Id", "42"))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
		mvc.perform(post("/api/events/{id}/start", 7).principal(() -> "-42"))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

		verifyNoInteractions(rooms);
	}

	@ParameterizedTest
	@CsvSource({"NOT_HOST, 403, FORBIDDEN", "ROOM_NOT_FOUND, 404, NOT_FOUND", "ROOM_ENDED, 409, INVALID_STATE"})
	void mapsStartErrorsToTheCommonResponse(Reason reason, int statusCode, String code) throws Exception {
		when(rooms.start(7L, 42L)).thenThrow(new RoomStartException(reason));

		mvc.perform(post("/api/events/{id}/start", 7).principal(() -> "42"))
			.andExpect(status().is(statusCode))
			.andExpect(jsonPath("$.code").value(code))
			.andExpect(jsonPath("$.message").isNotEmpty());
	}

	@ParameterizedTest
	@ValueSource(strings = {"api", "chat", "persister"})
	void registersTheControllerOnlyForApi(String role) {
		new ApplicationContextRunner()
			.withPropertyValues("spring.profiles.active=" + role)
			.withBean(RoomStartService.class, () -> rooms)
			.withUserConfiguration(RoomStartController.class)
			.run(context -> assertThat(context.getBeansOfType(RoomStartController.class))
				.hasSize("api".equals(role) ? 1 : 0));
	}
}
