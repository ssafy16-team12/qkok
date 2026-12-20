package com.team12.platform.question.classifier;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

class QuestionBenchmarkTest {
	@Test
	void normalizesWithoutRemovingQualifiers() {
		assertThat(BenchmarkEmbedding.normalize("혹시 다음 행사 몇시에 시작하나요?")).isEqualTo("시간 다음 행사 몇 시에 시작하나요");
		assertThat(BenchmarkEmbedding.normalize("주차장 위치 좀 알려주세요")).isEqualTo("장소 주차장 위치");
		assertThat(BenchmarkEmbedding.normalize("환불 안 되나요?")).contains("안");
	}

	@Test
	void sendsBothModelsWithEqualDimensionsAndMasksBeforeNormalization() throws Exception {
		try (var server = new GmsTestServer()) {
			var sample = new QuestionBenchmark.Topic("주차", "tune", List.of("주차 위치 test@example.org 알려주세요", "주차 어디?",
				"주차장 위치?", "주차비 얼마?", "주차 요금?", "비용은?", "감사", "ㅋㅋㅋ"));
			var report = QuestionBenchmark.run(List.of(sample), server.baseUrl(), "test", "simulation");
			assertThat(report.runs()).hasSize(4);
			assertThat(report.predictions()).hasSize(8);
			assertThat(report.times()).hasSize(9).allSatisfy(t -> assertThat(t.size()).isBetween(1, 5));
			var bodies = server.requests().stream().map(GmsTestServer.Request::body).filter(b -> b.has("input"))
				.toList();
			assertThat(bodies).hasSize(8).allSatisfy(b -> {
				assertThat(b.path("dimensions").intValue()).isEqualTo(1536);
				assertThat(b.toString()).doesNotContain("test@example.org");
			});
			for (String model : QuestionBenchmark.MODELS) {
				var matching = bodies.stream().filter(b -> model.equals(b.path("model").stringValue())).toList();
				assertThat(matching).hasSize(4);
				assertThat(matching).anyMatch(b -> b.toString().contains("장소 주차"));
			}
		}
	}
}
