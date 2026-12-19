package com.team12.platform.question.classifier;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import com.team12.platform.question.classifier.AiRetryPolicy.Stage;

import io.micrometer.core.instrument.MeterRegistry;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
@Profile("classifier")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class QuestionFailureAlerts {
	static final String METRIC = "qkok.question.classification.failures";
	private final MeterRegistry metrics;

	// 실패 상태가 실제로 커밋된 뒤에만 기록한다. 행사 번호는 지표 태그에 넣지 않는다.
	@TransactionalEventListener
	public void report(TerminalFailure failure) {
		log.warn("QUESTION_CLASSIFICATION_FAILED roomId={} stage={} state={} reason={} count={}",
			failure.roomId(), failure.stage(), failure.stage().failureState(), failure.reason(), failure.count());
		metrics.counter(METRIC, "stage", failure.stage().name(), "reason", failure.reason())
			.increment(failure.count());
	}

	record TerminalFailure(long roomId, Stage stage, String reason, int count) {
	}
}
