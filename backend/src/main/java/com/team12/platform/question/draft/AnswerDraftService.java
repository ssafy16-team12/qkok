package com.team12.platform.question.draft;

import java.text.Normalizer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.concurrent.Semaphore;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.team12.platform.common.exception.ApiException;
import com.team12.platform.question.classifier.QuestionTextMasker;

import lombok.extern.slf4j.Slf4j;

/**
 * 호스트 AI 답변 초안(F1310). PostgreSQL 조회 → GMS 호출 → MySQL 저장 순서로, 어느 단계도 트랜잭션을 길게 잡지 않는다.
 * MySQL 저장이 실패해도 초안은 돌려주고 {@code saved=false}로 알린다.
 */
@Slf4j
@Service
@Profile("api")
@ConditionalOnProperty(prefix = "qkok.answer-draft", name = "enabled", havingValue = "true")
public class AnswerDraftService {
	static final int MAX_INSTRUCTION_LENGTH = 300;
	private static final Set<String> DRAFTABLE_GROUPS = Set.of("OPEN", "ANSWERING");

	private final AnswerDraftContextRepository contexts;
	private final AnswerDraftWriter writer;
	private final AnswerDraftMapper mapper;
	private final Duration timeout;
	private final Semaphore permits;
	private final Clock clock;
	private final QuestionTextMasker masker = new QuestionTextMasker();

	@Autowired
	AnswerDraftService(AnswerDraftContextRepository contexts, AnswerDraftWriter writer, AnswerDraftMapper mapper,
		@Value("${qkok.answer-draft.timeout:PT20S}")
		Duration timeout,
		@Value("${qkok.answer-draft.max-concurrent:10}")
		int maxConcurrent) {
		this(contexts, writer, mapper, timeout, maxConcurrent, Clock.systemUTC());
	}

	AnswerDraftService(AnswerDraftContextRepository contexts, AnswerDraftWriter writer, AnswerDraftMapper mapper,
		Duration timeout, int maxConcurrent, Clock clock) {
		if (maxConcurrent < 1 || !timeout.isPositive()) {
			throw new IllegalArgumentException("qkok.answer-draft의 동시 호출 한도와 시간 제한은 양수여야 합니다.");
		}
		this.contexts = contexts;
		this.writer = writer;
		this.mapper = mapper;
		this.timeout = timeout;
		this.permits = new Semaphore(maxConcurrent);
		this.clock = clock;
	}

	public AnswerDraft draft(long groupId, long userId,
		@Nullable
		String instruction) {
		String request = instruction == null ? "" : instruction.strip();
		if (request.codePointCount(0, request.length()) > MAX_INSTRUCTION_LENGTH) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "지시문은 300자 이하로 입력해 주세요.");
		}
		var context = contexts.find(groupId)
			.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "질문 묶음을 찾을 수 없습니다."));
		if (context.hostId() != userId) {
			throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "행사 호스트만 답변 초안을 만들 수 있습니다.");
		}
		if (!"LIVE".equals(context.eventStatus()) || !DRAFTABLE_GROUPS.contains(context.groupStatus())
			|| context.representativeText() == null) {
			throw new ApiException(HttpStatus.CONFLICT, "INVALID_STATE", "진행 중인 행사의 답변 전이나 답변 중인 묶음만 초안을 만들 수 있습니다.");
		}
		// 기다리지 않고 바로 거절해 요청 스레드가 AI 대기열에 묶이지 않게 한다.
		if (!permits.tryAcquire()) {
			throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "AI_BUSY", "AI 요청이 많습니다. 잠시 후 다시 시도해 주세요.");
		}
		// AI에 보내는 값과 MySQL에 남기는 지시문 모두 마스킹한 값만 쓴다.
		String maskedRequest = mask(request);
		long start = System.nanoTime();
		String draft;
		try {
			draft = writer.write(mask(context.title()), mask(context.representativeText()),
				maskedRequest, timeout);
		} catch (AnswerDraftWriter.Failure failure) {
			throw failure.timedOut()
				? new ApiException(HttpStatus.GATEWAY_TIMEOUT, "AI_TIMEOUT", "AI 응답이 늦어지고 있습니다. 다시 시도해 주세요.")
				: new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "AI_UNAVAILABLE", "지금은 AI 답변 초안을 만들 수 없습니다.");
		} finally {
			permits.release();
		}
		int latencyMs = (int)Duration.ofNanos(System.nanoTime() - start).toMillis();
		Instant createdAt = clock.instant();
		var row = new AnswerDraftRow(context.eventId(), groupId, userId, maskedRequest, draft, writer.model(),
			latencyMs,
			LocalDateTime.ofInstant(createdAt, ZoneOffset.UTC));
		return new AnswerDraft(save(row), draft, createdAt);
	}

	/** 전각 숫자와 기호(０１０, ＠)도 가려지도록 분류기와 같이 NFKC로 정규화한 뒤 마스킹한다. */
	private String mask(String text) {
		return masker.mask(Normalizer.normalize(text, Normalizer.Form.NFKC));
	}

	@Nullable
	private Long save(AnswerDraftRow row) {
		try {
			mapper.insert(row);
			return row.getId();
		} catch (RuntimeException exception) {
			// 기록은 부가 기능이라 어떤 저장 오류도 초안 응답을 막지 않는다. 원문(지시문, 초안)은 로그에 남기지 않는다.
			log.warn("AI 답변 초안 저장 실패 groupId={} cause={}", row.getGroupId(), exception.getClass().getSimpleName());
			return null;
		}
	}

	public record AnswerDraft(@Nullable Long draftId, String draft, Instant createdAt) {
		public boolean saved() {
			return draftId != null;
		}
	}
}
