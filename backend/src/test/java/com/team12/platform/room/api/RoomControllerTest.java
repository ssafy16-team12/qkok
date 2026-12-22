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

import java.time.OffsetDateTime;
import java.util.List;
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
import com.team12.platform.room.service.RoomParticipationException;
import com.team12.platform.room.service.RoomParticipationException.Reason;
import com.team12.platform.room.service.RoomParticipationService;
import com.team12.platform.room.service.RoomParticipationService.JoinedRoom;
import com.team12.platform.room.service.RoomParticipationService.Role;
import com.team12.platform.room.service.RoomParticipationService.RoomVisit;

class RoomControllerTest {
	private RoomCreationService rooms;
	private RoomLookupService roomLookup;
	private RoomParticipationService participation;
	private MockMvc mvc;

	@BeforeEach
	void setUp() {
		rooms = mock(RoomCreationService.class);
		roomLookup = mock(RoomLookupService.class);
		participation = mock(RoomParticipationService.class);
		mvc = MockMvcBuilders.standaloneSetup(new RoomController(rooms, roomLookup, participation))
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

	@Test
	void joinsWithTheAuthenticatedUserAndReturnsActiveGiveaways() throws Exception {
		when(participation.join(7L, 42L)).thenReturn(new RoomVisit(7L, "큐콕 행사", "LIVE", Role.PARTICIPANT, List.of()));

		mvc.perform(post("/api/events/{id}/join", 7).principal(() -> "42").header("X-User-Id", "8"))
			.andExpect(status().isOk())
			.andExpect(content().json("""
				{"id":7,"title":"큐콕 행사","status":"LIVE","myRole":"PARTICIPANT","activeGiveaways":[]}
				""", JsonCompareMode.STRICT));

		verify(participation).join(7L, 42L);
	}

	@Test
	void listsTheAuthenticatedUsersJoinedRoomsWithTheirRoles() throws Exception {
		when(participation.findJoinedRooms(42L)).thenReturn(List.of(
			new JoinedRoom(9L, "새 행사", "LIVE", Role.HOST, OffsetDateTime.parse("2026-12-22T01:00:00Z")),
			new JoinedRoom(7L, "지난 행사", "ENDED", Role.PARTICIPANT, OffsetDateTime.parse("2026-12-21T01:00:00Z"))));

		mvc.perform(get("/api/me/events").principal(() -> "42"))
			.andExpect(status().isOk())
			.andExpect(content().json("""
				[{"id":9,"title":"새 행사","status":"LIVE","myRole":"HOST","joinedAt":"2026-12-22T01:00:00Z"},
				{"id":7,"title":"지난 행사","status":"ENDED","myRole":"PARTICIPANT","joinedAt":"2026-12-21T01:00:00Z"}]
				""", JsonCompareMode.STRICT));
	}

	@Test
	void rejectsAnUnauthenticatedJoinedRoomsRequest() throws Exception {
		mvc.perform(get("/api/me/events"))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

		verifyNoInteractions(participation);
	}

	@Test
	void restoresAnExistingHostsRoleForAnEndedRoom() throws Exception {
		when(participation.findJoinedRoom(7L, 42L))
			.thenReturn(new RoomVisit(7L, "큐콕 행사", "ENDED", Role.HOST, List.of()));

		mvc.perform(get("/api/events/{id}", 7).principal(() -> "42"))
			.andExpect(status().isOk())
			.andExpect(content().json("""
				{"id":7,"title":"큐콕 행사","status":"ENDED","myRole":"HOST","activeGiveaways":[]}
				""", JsonCompareMode.STRICT));
	}

	@Test
	void rejectsUnauthenticatedJoinAndDetailsRequests() throws Exception {
		mvc.perform(post("/api/events/{id}/join", 7).header("X-User-Id", "42"))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
		mvc.perform(get("/api/events/{id}", 7).principal(() -> "-42"))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

		verifyNoInteractions(participation);
	}

	@Test
	void returnsNotJoinedWhenUserCannotReadRoomDetails() throws Exception {
		when(participation.findJoinedRoom(7L, 42L)).thenThrow(new RoomParticipationException(Reason.NOT_JOINED));

		mvc.perform(get("/api/events/{id}", 7).principal(() -> "42"))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("NOT_JOINED"));
	}

	@Test
	void rejectsParticipationInAnEndedRoom() throws Exception {
		when(participation.join(7L, 42L)).thenThrow(new RoomParticipationException(Reason.ROOM_ENDED));

		mvc.perform(post("/api/events/{id}/join", 7).principal(() -> "42"))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("INVALID_STATE"))
			.andExpect(jsonPath("$.message").value("종료된 행사에는 입장할 수 없습니다."));
	}

	@Test
	void returnsNotFoundWhenTheRoomDoesNotExist() throws Exception {
		when(participation.join(7L, 42L)).thenThrow(new RoomParticipationException(Reason.ROOM_NOT_FOUND));

		mvc.perform(post("/api/events/{id}/join", 7).principal(() -> "42"))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("NOT_FOUND"));
	}

	@ParameterizedTest
	@ValueSource(strings = {"api", "chat", "persister"})
	void registersTheControllerOnlyForApi(String role) {
		new ApplicationContextRunner()
			.withPropertyValues("spring.profiles.active=" + role)
			.withBean(RoomCreationService.class, () -> rooms)
			.withBean(RoomLookupService.class, () -> roomLookup)
			.withBean(RoomParticipationService.class, () -> participation)
			.withUserConfiguration(RoomController.class)
			.run(context -> assertThat(context.getBeansOfType(RoomController.class))
				.hasSize("api".equals(role) ? 1 : 0));
	}
}
