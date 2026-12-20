package com.team12.platform.question.classifier;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.util.Assert;

import com.team12.platform.question.classifier.AiBatchProcessor.ItemResult;
import com.team12.platform.question.classifier.AiCallException.Reason;
import com.team12.platform.question.classifier.SemanticReview.Decision;

@Service
@Profile("classifier & !local")
@ConditionalOnProperty(name = "qkok.ai.gms.enabled", havingValue = "true")
final class SemanticReviewService implements AutoCloseable {
	private static final int MAX_PARALLEL = 4;
	private static final int MAX_WINDOW = GmsQuestionModels.MAX_BATCH_SIZE * MAX_PARALLEL;
	private static final Duration CALL_LIMIT = Duration.ofSeconds(10);

	private final GmsSemanticReviewer reviewer;
	private final AiBatchProcessor processor = new AiBatchProcessor();
	private final ThreadPoolExecutor calls;

	SemanticReviewService(GmsQuestionModels models,
		@Value("${qkok.classifier.ai.max-concurrent-rooms:4}")
		int concurrency) {
		Assert.isTrue(concurrency > 0, "동시 호출 한도는 양수여야 합니다.");
		reviewer = new GmsSemanticReviewer(models);
		int limit = Math.min(concurrency, MAX_PARALLEL);
		// 모든 행사에서 실행기를 공유한다. 한 구간까지 대기시키고 넘치는 묶음은 호출하지 않는다.
		calls = new ThreadPoolExecutor(limit, limit, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(MAX_PARALLEL),
			Thread.ofPlatform().daemon().name("semantic-review-", 0).factory());
	}

	/** 한 행사에서 준비된 최대 20건을 받는다. 대기와 분할 호출을 포함해 남은 시간을 공유한다. */
	List<ItemResult<Decision>> review(List<SemanticReview> requests, Duration remaining) throws InterruptedException {
		var window = List.copyOf(requests);
		if (window.isEmpty()) {
			return List.of();
		}
		long room = window.getFirst().question().roomId();
		if (window.size() > MAX_WINDOW || window.stream().anyMatch(r -> r.question().roomId() != room)
			|| window.stream().map(r -> r.question().id()).distinct().count() != window.size()) {
			throw new IllegalArgumentException("한 행사의 서로 다른 질문을 최대 20건까지 재판정할 수 있습니다.");
		}
		if (!remaining.isPositive()) {
			return deferred(window.size());
		}
		long deadline = System.nanoTime() + remaining.toNanos();
		var pending = new ArrayList<Pending>();
		try {
			for (int start = 0; start < window.size(); start += GmsQuestionModels.MAX_BATCH_SIZE) {
				int end = Math.min(start + GmsQuestionModels.MAX_BATCH_SIZE, window.size());
				pending.add(submit(window.subList(start, end), deadline));
			}
			var results = new ArrayList<ItemResult<Decision>>(window.size());
			for (var batch : pending) {
				results.addAll(batch.await(deadline));
			}
			return List.copyOf(results);
		} finally {
			pending.forEach(batch -> batch.future.cancel(true));
			calls.purge();
		}
	}

	private Pending submit(List<SemanticReview> batch, long deadline) {
		var started = new AtomicBoolean();
		try {
			return new Pending(batch.size(), started, calls.submit(() -> processor.process(batch,
				() -> Duration.ofNanos(deadline - System.nanoTime()), CALL_LIMIT, (items, timeout) -> {
					started.set(true);
					return reviewer.review(items, timeout);
				})));
		} catch (RejectedExecutionException full) {
			return new Pending(batch.size(), started, CompletableFuture.completedFuture(deferred(batch.size())));
		}
	}

	private static List<ItemResult<Decision>> deferred(int size) {
		return Collections.nCopies(size, new ItemResult.Deferred<>(GmsQuestionModels.MAX_BATCH_SIZE));
	}

	private record Pending(int size, AtomicBoolean started, Future<List<ItemResult<Decision>>> future) {
		List<ItemResult<Decision>> await(long deadline) throws InterruptedException {
			try {
				// 앞 묶음이 시간을 다 써도 마감 전에 끝난 다른 묶음의 결과는 유지한다.
				return future.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
			} catch (TimeoutException timeout) {
				future.cancel(true);
				if (!started.get()) {
					return deferred(size);
				}
				return Collections.nCopies(size, new ItemResult.Failure<>(Reason.TRANSIENT));
			} catch (ExecutionException unexpected) {
				throw new IllegalStateException("의미 재판정 실행에 실패했습니다.", unexpected.getCause());
			}
		}
	}

	@Override
	public void close() {
		calls.shutdownNow();
	}
}
