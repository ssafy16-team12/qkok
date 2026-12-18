package com.team12.platform.question.classifier;

import java.time.Duration;

import com.team12.platform.question.classifier.AiCallException.Reason;

public final class AiRetryPolicy {
	private static final long MAX_DELAY_SECONDS = 60;

	public Decision decide(Stage stage, int failedAttempts, Reason reason) {
		if (failedAttempts < 1) {
			throw new IllegalArgumentException("실패 횟수에는 방금 실패한 시도도 포함해야 합니다.");
		}
		boolean retryable = switch (reason) {
			case TRANSIENT, RESPONSE_FORMAT -> true;
			case INPUT_ERROR, REQUEST_REJECTED -> false;
		};
		if (!retryable || failedAttempts >= stage.maxAttempts) {
			return new Decision.Stop(stage.failureState);
		}
		long delaySeconds = Math.min(1L << failedAttempts, MAX_DELAY_SECONDS);
		return new Decision.Retry(Duration.ofSeconds(delaySeconds));
	}

	public enum Stage {
		LLM(3, FailureState.UNVERIFIED),
		EMBEDDING(5, FailureState.FAILED);

		private final int maxAttempts;
		private final FailureState failureState;

		Stage(int maxAttempts, FailureState failureState) {
			this.maxAttempts = maxAttempts;
			this.failureState = failureState;
		}

		int maxAttempts() {
			return maxAttempts;
		}

		FailureState failureState() {
			return failureState;
		}
	}

	public enum FailureState {
		UNVERIFIED,
		FAILED
	}

	public sealed interface Decision {
		record Retry(Duration delay) implements Decision {
		}

		record Stop(FailureState state) implements Decision {
		}
	}
}
