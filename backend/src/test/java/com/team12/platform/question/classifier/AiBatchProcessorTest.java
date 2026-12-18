package com.team12.platform.question.classifier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.team12.platform.question.classifier.AiBatchProcessor.ItemResult.Failure;
import com.team12.platform.question.classifier.AiBatchProcessor.ItemResult.Success;
import com.team12.platform.question.classifier.AiCallException.Reason;

class AiBatchProcessorTest {
	private final AiBatchProcessor processor = new AiBatchProcessor();

	@Test
	void skipsTheCallForAnEmptyBatch() {
		assertThat(processor.process(List.<String>of(), batch -> {
			throw new AssertionError("빈 묶음을 호출했습니다.");
		})).isEmpty();
	}

	@Test
	void isolatesOnlyBadItemsAndKeepsTheRemainingResultsInOrder() {
		List<List<Integer>> calls = new ArrayList<>();

		var results = processor.process(List.of(1, 2, 3, 4, 5), batch -> {
			calls.add(batch);
			if (batch.contains(2) || batch.contains(4)) {
				throw new AiCallException(Reason.INPUT_ERROR);
			}
			return batch.stream().map(value -> value * 10).toList();
		});

		assertThat(results).containsExactly(new Success<>(10), new Failure<>(Reason.INPUT_ERROR),
			new Success<>(30), new Failure<>(Reason.INPUT_ERROR), new Success<>(50));
		assertThat(calls).containsExactly(List.of(1, 2, 3, 4, 5), List.of(1, 2), List.of(1), List.of(2),
			List.of(3, 4, 5), List.of(3), List.of(4, 5), List.of(4), List.of(5));
	}

	@Test
	void preservesSuccessfulResultsWhenAnotherSubsetFailsTransiently() {
		List<List<Integer>> calls = new ArrayList<>();

		var results = processor.process(List.of(1, 2, 3, 4), batch -> {
			calls.add(batch);
			if (batch.equals(List.of(1, 2))) {
				throw new AiCallException(Reason.TRANSIENT);
			}
			if (batch.contains(4)) {
				throw new AiCallException(Reason.INPUT_ERROR);
			}
			return batch;
		});

		assertThat(results).containsExactly(new Failure<>(Reason.TRANSIENT), new Failure<>(Reason.TRANSIENT),
			new Success<>(3), new Failure<>(Reason.INPUT_ERROR));
		assertThat(calls).containsExactly(List.of(1, 2, 3, 4), List.of(1, 2), List.of(3, 4), List.of(3), List.of(4));
	}

	@ParameterizedTest
	@EnumSource(value = Reason.class, names = {"TRANSIENT", "RESPONSE_FORMAT", "REQUEST_REJECTED"})
	void doesNotSplitOnFailuresThatCannotBeIsolated(Reason reason) {
		List<List<Integer>> calls = new ArrayList<>();

		var results = processor.process(List.of(1, 2), batch -> {
			calls.add(batch);
			throw new AiCallException(reason);
		});

		assertThat(results).containsExactly(new Failure<>(reason), new Failure<>(reason));
		assertThat(calls).containsExactly(List.of(1, 2));
	}

	@Test
	void rejectsTheEntireResponseWhenAnItemIsMissing() {
		var results = processor.process(List.of(1, 2), batch -> List.of(10));

		assertThat(results).containsExactly(new Failure<>(Reason.RESPONSE_FORMAT),
			new Failure<>(Reason.RESPONSE_FORMAT));
	}

	@Test
	void rejectsTheEntireResponseWhenAnItemIsNull() {
		var results = processor.process(List.of(1, 2), batch -> Arrays.asList(10, null));

		assertThat(results).containsExactly(new Failure<>(Reason.RESPONSE_FORMAT),
			new Failure<>(Reason.RESPONSE_FORMAT));
	}

	@Test
	void leavesUnexpectedExceptionsVisibleToTheCaller() {
		assertThatThrownBy(() -> processor.process(List.of(1, 2), batch -> {
			throw new IllegalStateException("테스트 오류");
		})).isInstanceOf(IllegalStateException.class);
	}

	@ParameterizedTest
	@ValueSource(booleans = {true, false})
	void treatsLateResponsesAsTransientEvenIfTheBatchStillHasTime(boolean inputError) {
		var remaining = new AtomicReference<>(Duration.ofSeconds(25));
		List<List<Integer>> calls = new ArrayList<>();

		var results = processor.process(List.of(1, 2), remaining::get, Duration.ofSeconds(20), (items, timeout) -> {
			calls.add(items);
			assertThat(timeout).isEqualTo(Duration.ofSeconds(20));
			remaining.set(Duration.ofSeconds(4));
			if (inputError) {
				throw new AiCallException(Reason.INPUT_ERROR);
			}
			return items;
		});

		assertThat(results).containsExactly(new Failure<>(Reason.TRANSIENT), new Failure<>(Reason.TRANSIENT));
		assertThat(calls).containsExactly(List.of(1, 2));
	}
}
