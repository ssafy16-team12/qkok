package com.team12.platform.question.classifier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.team12.platform.question.classifier.AiCallException.Reason;
import com.team12.platform.question.classifier.AiRetryPolicy.Decision.Retry;
import com.team12.platform.question.classifier.AiRetryPolicy.Decision.Stop;
import com.team12.platform.question.classifier.AiRetryPolicy.FailureState;
import com.team12.platform.question.classifier.AiRetryPolicy.Stage;

class AiRetryPolicyTest {
	private final AiRetryPolicy policy = new AiRetryPolicy();

	@ParameterizedTest
	@CsvSource({
		"LLM, 1, TRANSIENT, 2",
		"LLM, 2, RESPONSE_FORMAT, 4",
		"EMBEDDING, 1, TRANSIENT, 2",
		"EMBEDDING, 2, TRANSIENT, 4",
		"EMBEDDING, 3, TRANSIENT, 8",
		"EMBEDDING, 4, RESPONSE_FORMAT, 16"
	})
	void schedulesRetryWithExponentialDelay(Stage stage, int attempts, Reason reason, long seconds) {
		assertThat(policy.decide(stage, attempts, reason)).isEqualTo(new Retry(Duration.ofSeconds(seconds)));
	}

	@ParameterizedTest
	@CsvSource({
		"LLM, 3, TRANSIENT, UNVERIFIED",
		"LLM, 4, RESPONSE_FORMAT, UNVERIFIED",
		"EMBEDDING, 5, TRANSIENT, FAILED",
		"EMBEDDING, 5, RESPONSE_FORMAT, FAILED",
		"LLM, 1, REQUEST_REJECTED, UNVERIFIED",
		"EMBEDDING, 1, INPUT_ERROR, FAILED"
	})
	void stopsAtTheStageLimitOrOnPermanentFailure(Stage stage, int attempts, Reason reason, FailureState state) {
		assertThat(policy.decide(stage, attempts, reason)).isEqualTo(new Stop(state));
	}

	@Test
	void requiresTheAttemptThatJustFailedToBeCounted() {
		assertThatIllegalArgumentException().isThrownBy(() -> policy.decide(Stage.LLM, 0, Reason.TRANSIENT));
	}
}
