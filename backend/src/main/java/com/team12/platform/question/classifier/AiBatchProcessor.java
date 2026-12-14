package com.team12.platform.question.classifier;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

import com.team12.platform.question.classifier.AiCallException.Reason;

public final class AiBatchProcessor {
	/**
	 * 호출 함수는 응답 식별자를 검증하고 입력 순서에 맞는 결과를 반환합니다.
	 * 식별자가 어긋나거나 분리 가능한 입력 오류가 나면 해당 사유를 담은 AiCallException을 던집니다.
	 */
	public <I, O> List<ItemResult<O>> process(List<I> inputs, Function<List<I>, List<O>> call) {
		List<I> batch = List.copyOf(inputs);
		if (batch.isEmpty()) {
			return List.of();
		}

		List<ItemResult<O>> results = new ArrayList<>(batch.size());
		processBatch(batch, call, results);
		return List.copyOf(results);
	}

	private <I, O> void processBatch(List<I> batch, Function<List<I>, List<O>> call, List<ItemResult<O>> results) {
		List<O> response;
		try {
			response = call.apply(batch);
		} catch (AiCallException exception) {
			if (exception.reason() == Reason.INPUT_ERROR && batch.size() > 1) {
				int middle = batch.size() / 2;
				processBatch(batch.subList(0, middle), call, results);
				processBatch(batch.subList(middle, batch.size()), call, results);
			} else {
				results.addAll(Collections.nCopies(batch.size(), new ItemResult.Failure<>(exception.reason())));
			}
			return;
		}
		if (response == null || response.size() != batch.size() || response.stream().anyMatch(Objects::isNull)) {
			results.addAll(Collections.nCopies(batch.size(), new ItemResult.Failure<>(Reason.RESPONSE_FORMAT)));
			return;
		}
		for (O value : response) {
			results.add(new ItemResult.Success<>(value));
		}
	}

	public sealed interface ItemResult<T> {
		record Success<T>(T value) implements ItemResult<T> {
		}

		record Failure<T>(Reason reason) implements ItemResult<T> {
		}
	}
}
