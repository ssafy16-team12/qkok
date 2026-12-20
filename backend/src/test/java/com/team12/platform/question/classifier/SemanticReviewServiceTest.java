package com.team12.platform.question.classifier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.team12.platform.question.classifier.AiBatchProcessor.ItemResult;
import com.team12.platform.question.classifier.AiCallException.Reason;
import com.team12.platform.question.classifier.SemanticReview.Decision;
import com.team12.platform.question.classifier.SemanticReview.Question;

import tools.jackson.databind.node.JsonNodeFactory;

class SemanticReviewServiceTest {
	private static final Duration LIMIT = Duration.ofSeconds(10);
	private final GmsTestServer server = new GmsTestServer();
	private final GmsModelConfiguration config = new GmsModelConfiguration();
	private final GmsQuestionModels models = new GmsQuestionModels(
		config.gmsChatModel(server.baseUrl(), "test"), config.gmsEmbeddingModel(server.baseUrl(), "test"));

	@AfterEach
	void close() {
		server.close();
	}

	@Test
	void reviewUsesSamePermitAndDeadlineAsClassificationAndEmbedding() throws Exception {
		models.configureLimit(1);
		var started = new CountDownLatch(1);
		var gate = new CountDownLatch(1);
		server.pauseChatUntil(body -> {
			started.countDown();
			return gate;
		});
		server.respondToReview(body -> "{\"q1\":1}");
		var input = List.of("어디에서 신청하나요?");
		var timeout = Duration.ofMillis(100);
		try (var service = new SemanticReviewService(models, 1);
			var tasks = Executors.newVirtualThreadPerTaskExecutor()) {
			var pending = tasks.submit(() -> service.review(window(1, 1), LIMIT));
			try {
				assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
				assertThatThrownBy(() -> models.classify(input, timeout)).isInstanceOf(AiCallException.class)
					.hasMessage("TRANSIENT");
				assertThatThrownBy(() -> models.embed(input, timeout)).isInstanceOf(AiCallException.class)
					.hasMessage("TRANSIENT");
				assertThat(server.requests()).hasSize(1);
			} finally {
				gate.countDown();
			}
			assertSelections(pending.get(5, TimeUnit.SECONDS), window(1, 1));
			assertThat(models.classify(input, LIMIT)).containsExactly(true);
			assertThat(models.embed(input, LIMIT)).hasSize(1);
		}
	}

	@ParameterizedTest
	@ValueSource(ints = {2, 4, 8})
	void sharesTheLimitAcrossRoomsAndKeepsInputOrder(int configured) throws Exception {
		int limit = Math.min(configured, 4);
		var full = new CountDownLatch(limit);
		var release = new CountDownLatch(1);
		server.pauseChatUntil(body -> {
			full.countDown();
			return release;
		});
		server.respondToReview(body -> {
			var answers = JsonNodeFactory.instance.objectNode();
			int count = GmsTestServer.chatInputs(body).size();
			for (int i = count; i > 0; i--) {
				answers.put("q" + i, 1);
			}
			return answers.toString();
		});
		try (var service = new SemanticReviewService(models, configured);
			var callers = Executors.newVirtualThreadPerTaskExecutor()) {
			var first = window(1, 12);
			var second = window(2, 13);
			var firstResult = callers.submit(() -> service.review(first, LIMIT));
			var secondResult = callers.submit(() -> service.review(second, LIMIT));
			try {
				assertThat(full.await(5, TimeUnit.SECONDS)).isTrue();
				assertThat(server.requests()).hasSize(limit);
			} finally {
				release.countDown();
			}
			assertSelections(firstResult.get(10, TimeUnit.SECONDS), first);
			assertSelections(secondResult.get(10, TimeUnit.SECONDS), second);
			assertThat(server.requests()).extracting(r -> GmsTestServer.chatInputs(r.body()).size())
				.containsExactlyInAnyOrder(5, 5, 2, 5, 5, 3);
			for (var request : server.requests()) {
				var inputs = GmsTestServer.chatInputs(request.body());
				assertThat(inputs).extracting(row -> row.path("질문").stringValue().split(" ")[0])
					.containsOnly(inputs.getFirst().path("질문").stringValue().split(" ")[0]);
			}
		}
	}

	@Test
	void retainsCompletedBatchesButDoesNotAcceptLateResults() throws Exception {
		var release = new CountDownLatch(1);
		server.pauseChatUntil(body -> GmsTestServer.chatInputs(body).size() == 5 ? release : new CountDownLatch(0));
		server.respondToReview(body -> "{\"q1\":1}");
		try (var service = new SemanticReviewService(models, 2)) {
			var queries = window(1, 6);
			var results = service.review(queries, Duration.ofSeconds(2));
			assertThat(results.subList(0, 5)).containsOnly(new ItemResult.Failure<>(Reason.TRANSIENT));
			assertSelections(results.subList(5, 6), queries.subList(5, 6));
			assertThat(server.requests()).hasSize(2);
		} finally {
			release.countDown();
		}
	}

	@Test
	void defersQueuedBatchesThatNeverStartedAndReleasesTheSlot() throws Exception {
		var gate = new CountDownLatch(1);
		server.pauseChatUntil(gate);
		server.respondToReview(body -> "{\"q1\":1}");
		try (var service = new SemanticReviewService(models, 1)) {
			var results = service.review(window(1, 6), Duration.ofSeconds(1));
			assertThat(results.getLast()).isInstanceOf(ItemResult.Deferred.class);
			assertThat(server.requests()).hasSize(1);
			gate.countDown();
			var next = window(2, 1);
			assertSelections(service.review(next, LIMIT), next);
			assertThat(server.requests()).hasSize(2);
		} finally {
			gate.countDown();
		}
	}

	@Test
	void isolatesInvalidAnswersToTheirOwnBatch() throws Exception {
		server.respondToReview(body -> "{\"q1\":1}");
		try (var service = new SemanticReviewService(models, 4)) {
			var requests = window(1, 6);
			var results = service.review(requests, LIMIT);
			assertThat(results.subList(0, 5)).containsOnly(new ItemResult.Failure<>(Reason.RESPONSE_FORMAT));
			assertSelections(results.subList(5, 6), requests.subList(5, 6));
		}
	}

	@Test
	void separatesRateLimitsFromNoMatchAndNeverRetriesRateLimitsInline() throws Exception {
		try (var service = new SemanticReviewService(models, 4)) {
			server.setChatStatus(429);
			var requests = window(1, 5);
			assertThat(service.review(requests, LIMIT)).hasSize(5)
				.containsOnly(new ItemResult.Failure<>(Reason.TRANSIENT));
			assertThat(server.requests()).hasSize(1);
			server.setChatStatus(200);
			server.respondToReview(body -> "{\"q1\":0}");
			assertThat(service.review(window(1, 1), LIMIT).getFirst()).isInstanceOf(ItemResult.Success.class);
		}
	}

	@Test
	void skipsExpiredBudgetsAndRejectsInvalidWindowsBeforeAnyNetworkCall() throws Exception {
		try (var service = new SemanticReviewService(models, 4)) {
			var first = window(1, 1).getFirst();
			var other = window(2, 2).getLast();
			assertThat(service.review(List.of(), LIMIT)).isEmpty();
			assertThat(service.review(List.of(first), Duration.ZERO).getFirst())
				.isInstanceOf(ItemResult.Deferred.class);
			assertThatThrownBy(() -> service.review(List.of(first, other), LIMIT))
				.isInstanceOf(IllegalArgumentException.class);
			assertThatThrownBy(() -> service.review(List.of(first, first), LIMIT))
				.isInstanceOf(IllegalArgumentException.class);
			assertThatThrownBy(() -> service.review(window(1, 21), LIMIT)).isInstanceOf(IllegalArgumentException.class);
			assertThat(server.requests()).isEmpty();
		}
	}

	private List<SemanticReview> window(long room, int size) {
		return IntStream.rangeClosed(1, size).mapToObj(i -> new SemanticReview(
			new Question(room, i, 1, "행사" + room + " 주차 문의 " + i),
			List.of(new Question(room, 100 + i, 1, "주차장 위치가 궁금합니다")))).toList();
	}

	private void assertSelections(List<ItemResult<Decision>> results, List<SemanticReview> queries) {
		assertThat(results).hasSize(queries.size());
		for (int i = 0; i < queries.size(); i++) {
			var result = (ItemResult.Success<Decision>)results.get(i);
			var input = queries.get(i);
			assertThat(result.value().selectedFor(input)).contains(input.candidates().getFirst());
		}
	}
}
