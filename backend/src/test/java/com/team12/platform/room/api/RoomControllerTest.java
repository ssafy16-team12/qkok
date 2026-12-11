package com.team12.platform.room.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.team12.platform.common.exception.ApiExceptionHandler;
import com.team12.platform.room.repository.RoomRepository.RoomSummary;
import com.team12.platform.room.service.InvalidRoomTitleException;
import com.team12.platform.room.service.RoomCreationService;
import com.team12.platform.room.service.RoomCreationService.CreatedRoom;
import com.team12.platform.room.service.RoomLookupService;

class RoomControllerTest {
	private RoomCreationService rooms;
	private RoomLookupService roomLookup;
	private MockMvc mvc;

	@BeforeEach
	void setUp() {
		rooms = mock(RoomCreationService.class);
		roomLookup = mock(RoomLookupService.class);
		mvc = MockMvcBuilders.standaloneSetup(new RoomController(rooms, roomLookup))
			.setControllerAdvice(new ApiExceptionHandler())
			.build();
	}

	@ParameterizedTest
	@ValueSource(strings = {"SCHEDULED", "LIVE", "ENDED"})
	void returnsOnlyPublicRoomInformationWithoutLogin(String roomStatus) throws Exception {
		when(roomLookup.findByJoinCode("QKQK2345")).thenReturn(Optional.of(new RoomSummary(7L, "큐콕 행사", roomStatus)));

		mvc.perform(get("/api/events/by-code/{joinCode}", "QKQK2345"))
			.andExpect(status().isOk())
			.andExpect(content().json("""
				{"id":7,"title":"큐콕 행사","status":"%s"}
				""".formatted(roomStatus), JsonCompareMode.STRICT));

		verifyNoInteractions(rooms);
	}

	@Test
	void returnsTheCommonNotFoundResponseForAnUnknownJoinCode() throws Exception {
		when(roomLookup.findByJoinCode("UNKNOWN2")).thenReturn(Optional.empty());

		mvc.perform(get("/api/events/by-code/{joinCode}", "UNKNOWN2"))
			.andExpect(status().isNotFound())
			.andExpect(content().json("""
				{"code":"NOT_FOUND","message":"요청한 대상을 찾을 수 없습니다."}
				""", JsonCompareMode.STRICT));
	}

	@Test
	void createsRoomForTheAuthenticatedUser() throws Exception {
		when(rooms.create(42L, "큐콕 행사")).thenReturn(new CreatedRoom(7L, "QKOK2345"));

		mvc.perform(post("/api/events").principal(() -> "42")
			.contentType(MediaType.APPLICATION_JSON)
			.content("""
				{"title":"큐콕 행사"}
				"""))
			.andExpect(status().isCreated())
			.andExpect(content().json("""
				{"id":7,"joinCode":"QKOK2345"}
				""", JsonCompareMode.STRICT));

		verify(rooms).create(42L, "큐콕 행사");
	}

	@ParameterizedTest
	@ValueSource(strings = {"큐콕 행사", ""})
	void rejectsARequestWithoutAnAuthenticatedPrincipalBeforeTitleValidation(String title) throws Exception {
		mvc.perform(post("/api/events").header("X-User-Id", "42")
			.contentType(MediaType.APPLICATION_JSON)
			.content("""
				{"title":"%s"}
				""".formatted(title)))
			.andExpect(status().isUnauthorized())
			.andExpect(content().json("""
				{"code":"UNAUTHENTICATED","message":"로그인이 필요합니다."}
				""", JsonCompareMode.STRICT));

		verifyNoInteractions(rooms);
	}

	@Test
	void rejectsANonNumericPrincipal() throws Exception {
		mvc.perform(post("/api/events").principal(() -> "anonymous")
			.contentType(MediaType.APPLICATION_JSON)
			.content("""
				{"title":"큐콕 행사"}
				"""))
			.andExpect(status().isUnauthorized());

		verifyNoInteractions(rooms);
	}

	@Test
	void returnsTheValidationCodeForAnInvalidTitle() throws Exception {
		when(rooms.create(42L, "")).thenThrow(new InvalidRoomTitleException());

		mvc.perform(post("/api/events").principal(() -> "42")
			.contentType(MediaType.APPLICATION_JSON)
			.content("""
				{"title":""}
				"""))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
			.andExpect(jsonPath("$.message").value("title 필드는 1자 이상 200자 이하여야 합니다."));
	}

	@ParameterizedTest
	@ValueSource(strings = {"api", "chat", "persister"})
	void registersTheControllerOnlyForApi(String role) {
		new ApplicationContextRunner()
			.withPropertyValues("spring.profiles.active=" + role)
			.withBean(RoomCreationService.class, () -> rooms)
			.withBean(RoomLookupService.class, () -> roomLookup)
			.withUserConfiguration(RoomController.class)
			.run(context -> assertThat(context.getBeansOfType(RoomController.class))
				.hasSize("api".equals(role) ? 1 : 0));
	}
}
