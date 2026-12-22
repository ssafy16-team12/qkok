package com.team12.platform.question.classifier;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
@Profile("classifier")
@RequiredArgsConstructor
class QuestionPlacementTrace {
	private final MeterRegistry metrics;

	enum Reason {
		RULE, NO_CANDIDATE, REVIEW_MATCH, REVIEW_DECLINED, REVIEW_FAILED, DEFERRED, REPLAN
	}

	record Event(long roomId, long questionId, Reason reason, String nearest, Long matchedGroup) {
	}

	// 롤백된 편입은 세지 않는다. 지표에는 고정된 분류값만 사용한다.
	@TransactionalEventListener
	public void record(Event event) {
		metrics.counter("qkok.question.placement", "reason", event.reason().name(), "nearest", event.nearest())
			.increment();
		log.debug("QUESTION_PLACEMENT roomId={} questionId={} reason={} nearest={} matchedGroup={}",
			event.roomId(), event.questionId(), event.reason(), event.nearest(), event.matchedGroup());
	}
}
