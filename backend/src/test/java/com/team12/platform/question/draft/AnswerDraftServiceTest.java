package com.team12.platform.question.draft;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;

import com.team12.platform.common.exception.ApiException;
import com.team12.platform.question.draft.AnswerDraftContextRepository.AnswerDraftContext;

class AnswerDraftServiceTest {
	private static final long GROUP = 7;
	private static final long HOST = 3;
	private static final Duration TIMEOUT = Duration.ofSeconds(20);
	private static final Instant NOW = Instant.parse("2026-12-22T05:00:00Z");

	private final AnswerDraftContextRepository contexts = mock(AnswerDraftContextRepository.class);
	private final AnswerDraftWriter writer = mock(AnswerDraftWriter.class);
	private final AnswerDraftMapper mapper = mock(AnswerDraftMapper.class);
	private AnswerDraftService service;

	@BeforeEach
	void setUp() {
		service = new AnswerDraftService(contexts, writer, mapper, TIMEOUT, 1, Clock.fixed(NOW, ZoneOffset.UTC));
		when(writer.model()).thenReturn("test-model");
		when(writer.write(anyString(), anyString(), anyString(), eq(TIMEOUT))).thenReturn("초안입니다.");
		doAnswer(invocation -> {
			invocation.<AnswerDraftRow>getArgument(0).setId(42L);
			return 1;
		}).when(mapper).insert(any());
	}

	@Test
	void savesDraftAndReturnsIt() {
		givenContext("LIVE", "OPEN");

		var draft = service.draft(GROUP, HOST, "  짧게  ");

		assertThat(draft.draftId()).isEqualTo(42L);
		assertThat(draft.saved()).isTrue();
		assertThat(draft.draft()).isEqualTo("초안입니다.");
		assertThat(draft.createdAt()).isEqualTo(NOW);
		var row = ArgumentCaptor.forClass(AnswerDraftRow.class);
		verify(mapper).insert(row.capture());
		assertThat(row.getValue().getEventId()).isEqualTo(11L);
		assertThat(row.getValue().getHostUserId()).isEqualTo(HOST);
		assertThat(row.getValue().getInstruction()).isEqualTo("짧게");
		assertThat(row.getValue().getModel()).isEqualTo("test-model");
	}

	@Test
	void masksPersonalDataBeforeSendingToAi() {
		when(contexts.find(GROUP)).thenReturn(Optional.of(new AnswerDraftContext(GROUP, 11, HOST, "데모데이",
			"LIVE", "OPEN", "자료는 a@b.com 으로 보내주세요")));

		service.draft(GROUP, HOST, "010-1234-5678로 연락 안내");

		verify(writer).write("데모데이", "자료는 [이메일] 으로 보내주세요", "[전화번호]로 연락 안내", TIMEOUT);
		var row = ArgumentCaptor.forClass(AnswerDraftRow.class);
		verify(mapper).insert(row.capture());
		assertThat(row.getValue().getInstruction()).isEqualTo("[전화번호]로 연락 안내");
	}

	@Test
	void masksFullWidthPersonalDataAfterNormalizing() {
		when(contexts.find(GROUP)).thenReturn(Optional.of(new AnswerDraftContext(GROUP, 11, HOST, "데모데이",
			"LIVE", "OPEN", "자료는 guest＠example.com 으로")));

		service.draft(GROUP, HOST, "０１０-１２３４-５６７８로 연락");

		verify(writer).write("데모데이", "자료는 [이메일] 으로", "[전화번호]로 연락", TIMEOUT);
		var row = ArgumentCaptor.forClass(AnswerDraftRow.class);
		verify(mapper).insert(row.capture());
		assertThat(row.getValue().getInstruction()).isEqualTo("[전화번호]로 연락");
	}

	@Test
	void returnsDraftEvenWhenSavingFails() {
		givenContext("LIVE", "ANSWERING");
		doThrow(new DataAccessResourceFailureException("MySQL down")).when(mapper).insert(any());

		var draft = service.draft(GROUP, HOST, null);

		assertThat(draft.saved()).isFalse();
		assertThat(draft.draftId()).isNull();
		assertThat(draft.draft()).isEqualTo("초안입니다.");
	}

	@Test
	void rejectsTooLongInstructionBeforeLookup() {
		assertError(() -> service.draft(GROUP, HOST, "가".repeat(301)), 400, "VALIDATION_FAILED");
		verify(contexts, never()).find(GROUP);
	}

	@Test
	void rejectsMissingGroupAndNonHost() {
		assertError(() -> service.draft(GROUP, HOST, null), 404, "NOT_FOUND");
		givenContext("LIVE", "OPEN");
		assertError(() -> service.draft(GROUP, 99, null), 403, "FORBIDDEN");
		verify(writer, never()).write(anyString(), anyString(), anyString(), any());
	}

	@Test
	void rejectsEndedEventAndAnsweredGroup() {
		givenContext("ENDED", "OPEN");
		assertError(() -> service.draft(GROUP, HOST, null), 409, "INVALID_STATE");
		givenContext("LIVE", "ANSWERED");
		assertError(() -> service.draft(GROUP, HOST, null), 409, "INVALID_STATE");
	}

	@Test
	void mapsAiTimeoutAndFailure() {
		givenContext("LIVE", "OPEN");
		when(writer.write(anyString(), anyString(), anyString(), eq(TIMEOUT)))
			.thenThrow(new AnswerDraftWriter.Failure(true))
			.thenThrow(new AnswerDraftWriter.Failure(false));

		assertError(() -> service.draft(GROUP, HOST, null), 504, "AI_TIMEOUT");
		assertError(() -> service.draft(GROUP, HOST, null), 503, "AI_UNAVAILABLE");
		verify(mapper, never()).insert(any());
	}

	@Test
	void rejectsImmediatelyWhenAllPermitsAreInUseAndReleasesAfterwards() {
		givenContext("LIVE", "OPEN");
		var nested = new AtomicReference<Throwable>();
		when(writer.write(anyString(), anyString(), anyString(), eq(TIMEOUT))).thenAnswer(invocation -> {
			try {
				service.draft(GROUP, HOST, null);
			} catch (ApiException busy) {
				nested.set(busy);
			}
			return "초안입니다.";
		}).thenReturn("두 번째 초안");

		service.draft(GROUP, HOST, null);

		assertThat(nested.get()).isInstanceOfSatisfying(ApiException.class,
			busy -> assertThat(busy.code()).isEqualTo("AI_BUSY"));
		assertThat(service.draft(GROUP, HOST, null).draft()).isEqualTo("두 번째 초안");
	}

	private void givenContext(String eventStatus, String groupStatus) {
		when(contexts.find(GROUP)).thenReturn(Optional.of(new AnswerDraftContext(GROUP, 11, HOST, "데모데이",
			eventStatus, groupStatus, "발표 자료는 공유되나요?")));
	}

	private static void assertError(Runnable call, int status, String code) {
		assertThatThrownBy(call::run).isInstanceOfSatisfying(ApiException.class, exception -> {
			assertThat(exception.status().value()).isEqualTo(status);
			assertThat(exception.code()).isEqualTo(code);
		});
	}
}
