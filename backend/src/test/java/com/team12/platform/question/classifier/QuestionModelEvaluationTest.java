package com.team12.platform.question.classifier;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.team12.platform.question.classifier.QuestionModelEvaluation.Chat;
import com.team12.platform.question.classifier.QuestionModelEvaluation.Dataset;
import com.team12.platform.question.classifier.QuestionModelEvaluation.GroupCase;
import com.team12.platform.question.classifier.QuestionModelEvaluation.Placement;

class QuestionModelEvaluationTest {
	@Test
	void usesMaskedBatchesAndReusesEmbeddingsWithoutClosedGroups() {
		try (var server = new GmsTestServer()) {
			var data = new Dataset(List.of(new Chat("1", "주차 가능한가요?", true),
				new Chat("2", "주차장 위치 알려주세요 test@example.org", true),
				new Chat("3", "주차비 있나요?", true), new Chat("4", "ㅋㅋㅋ", false)),
				List.of(new GroupCase("open", "1", List.of("2"), List.of("2"), null, "", null),
					new GroupCase("closed", "3", List.of("2"), List.of(), List.of("2"), "", null)));
			var models = QuestionModelEvaluation.models(server.baseUrl(), "test");
			var report = QuestionModelEvaluation.evaluate(data, models, "simulation");
			assertThat(report.questions()).extracting(QuestionModelEvaluation.Prediction::isQuestion)
				.containsExactly(true, true, true, false);
			assertThat(report.comparisons()).hasSize(5).allSatisfy(comparison -> {
				assertThat(comparison.placements()).containsExactly(new Placement("open", "2"),
					new Placement("closed", null));
			});
			assertThat(server.requests()).hasSize(2)
				.allSatisfy(request -> assertThat(request.body().toString()).doesNotContain("test@example.org"));
			assertThat(report.calls()).extracting(QuestionModelEvaluation.Call::size).containsExactly(1, 3);
		}
	}

	@Test
	void comparesTheBestMemberAndRepresentativeSeparately() {
		var sample = new GroupCase("case", "query", List.of("anchor"), List.of("anchor"), null, "",
			Map.of("anchor", List.of("near")));
		var vectors = Map.of("query", new float[] {1, 0}, "near", new float[] {1, 0}, "anchor", new float[] {3, 2.75f});
		assertThat(QuestionModelEvaluation.place(sample, vectors, QuestionMatchPolicy.CURRENT).attachTo())
			.isEqualTo("anchor");
		var stricter = new QuestionMatchPolicy(0.80, 0.80, 0.03);
		assertThat(QuestionModelEvaluation.place(sample, vectors, stricter).attachTo()).isNull();
	}

	@Test
	void rejectsWeakRepresentativesAndTies() {
		var policy = QuestionMatchPolicy.CURRENT;
		assertThat(policy.accepts(0.90, 0.69, null)).isFalse();
		assertThat(policy.accepts(0.90, 0.80, 0.89)).isFalse();
		assertThat(policy.accepts(0.80, 0.70, 0.70)).isTrue();
	}
}
