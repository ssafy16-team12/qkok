package com.team12.platform.question.classifier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.team12.platform.question.classifier.AiCallException.Reason;
import com.team12.platform.question.classifier.SemanticReview.Question;

class GmsSemanticReviewerTest {
	private static final Duration LIMIT = Duration.ofSeconds(5);
	private final GmsTestServer server = new GmsTestServer();
	private final GmsModelConfiguration config = new GmsModelConfiguration();
	private final GmsQuestionModels models = new GmsQuestionModels(
		config.gmsChatModel(server.baseUrl(), "test"), config.gmsEmbeddingModel(server.baseUrl(), "test"));
	private final GmsSemanticReviewer reviewer = new GmsSemanticReviewer(models);
	private final Question source = new Question(910001, 920001, 1, "문의는 abc@example.org https://example.org");
	private final Question first = new Question(910001, 930001, 1, "전화 010-1234-5678");
	private final Question second = new Question(910001, 940001, 1, "예약 123456789");
	private final SemanticReview query = new SemanticReview(source, List.of(first, second));

	@AfterEach
	void close() {
		server.close();
	}

	@Test
	void usesLargeOnlyWhenExplicitlySelectedAndKeepsTheDefaultProfile() {
		var texts = List.of("문의 abc@example.org", "주차");
		var vectors = models.embed(texts, LIMIT, GmsEmbeddingProfile.LARGE);
		assertThat(vectors.getFirst()).hasSize(1536);
		assertThat(vectors.getFirst()[0]).isEqualTo(1);
		assertThat(vectors.getLast()[1]).isEqualTo(1);
		models.embed(texts, LIMIT);
		var requests = server.requests();
		var large = requests.getFirst().body();
		assertThat(large.path("model").stringValue()).isEqualTo("text-embedding-3-large");
		assertThat(large.path("dimensions").intValue()).isEqualTo(1536);
		assertThat(large.path("input").toString()).contains("[이메일]").doesNotContain("example.org");
		assertThat(requests.getLast().body().path("model").stringValue()).isEqualTo("text-embedding-3-small");
		assertThat(GmsQuestionModels.EMBEDDING_PROFILE).isEqualTo("oai-te3s-1536-sym-v1");
		assertThat(GmsEmbeddingProfile.LARGE.getProfileId()).isEqualTo("oai-te3l-1536-sym-v1");
	}

	@Test
	void rejectsVectorsFromAnotherModelEvenWithTheSameDimensions() {
		server.overrideEmbeddingModel("text-embedding-3-small");
		assertThatThrownBy(() -> models.embed(List.of("신청은 어디서 하나요?"), LIMIT, GmsEmbeddingProfile.LARGE))
			.isInstanceOf(AiCallException.class).hasMessage(Reason.RESPONSE_FORMAT.name());
	}

	@Test
	void mapsLocalChoicesInRequestOrderAndMasksBothSides() {
		server.respondToReview(body -> "{\"q2\":0,\"q1\":2}");
		var other = new SemanticReview(first, List.of(second));
		var decisions = reviewer.review(List.of(query, other), LIMIT);
		assertThat(decisions.getFirst().selectedFor(query)).contains(second);
		assertThat(decisions.getLast().selectedFor(other)).isEmpty();
		var body = server.requests().getFirst().body();
		assertThat(body.path("model").stringValue()).isEqualTo("gpt-4o-mini");
		assertThat(body.path("messages").toString())
			.contains("[이메일]", "[전화번호]", "[숫자]")
			.doesNotContain("example.org", "010-1234", "123456789", "910001", "920001", "930001", "940001");
		var schema = body.path("response_format").path("json_schema");
		assertThat(schema.path("strict").booleanValue()).isTrue();
		var properties = schema.path("schema").path("properties");
		assertThat(properties.path("q1").path("enum").toString()).isEqualTo("[0,1,2]");
		assertThat(properties.path("q2").path("enum").toString()).isEqualTo("[0,1]");
	}

	@ParameterizedTest
	@ValueSource(strings = {"{}", "{\"q1\":1,\"q2\":0}", "{\"q1\":1,\"q1\":2}", "{\"q2\":1}",
		"{\"q1\":3}", "{\"q1\":-1}", "{\"q1\":1.0}", "{\"q1\":\"1\"}", "{\"q1\":1}{}", "not-json"})
	void rejectsMalformedOrUnassignedChoices(String output) {
		server.respondToReview(body -> output);
		assertThatThrownBy(() -> reviewer.review(List.of(query), LIMIT))
			.isInstanceOf(AiCallException.class).hasMessage(Reason.RESPONSE_FORMAT.name());
	}

	@Test
	void rejectsCrossRoomAndRepeatedCandidatesBeforeCallingGms() {
		var foreign = new Question(2, 3, 1, "다른 행사");
		assertThatThrownBy(() -> new SemanticReview(source, List.of(foreign)))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new SemanticReview(source, List.of(first, first)))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new SemanticReview(source, List.of(source)))
			.isInstanceOf(IllegalArgumentException.class);
		assertThat(server.requests()).isEmpty();
	}

	@Test
	void discardsStaleSelectionsWhenTheSourceOrCandidatesChange() {
		server.respondToReview(body -> "{\"q1\":1}");
		var decision = reviewer.review(List.of(query), LIMIT).getFirst();
		var edited = new Question(source.roomId(), source.id(), 2, source.text());
		var replaced = new Question(first.roomId(), first.id(), 2, "변경된 질문");
		assertThat(decision.selectedFor(new SemanticReview(edited, query.candidates()))).isEmpty();
		assertThat(decision.selectedFor(new SemanticReview(source, List.of(second)))).isEmpty();
		assertThat(decision.selectedFor(new SemanticReview(source, List.of(replaced)))).isEmpty();
		var added = new Question(source.roomId(), 5, 1, "새 대표 질문");
		assertThat(decision.selectedFor(new SemanticReview(source, List.of(first, added)))).isEmpty();
		assertThat(decision.selectedFor(new SemanticReview(source, List.of(second, first)))).contains(first);
	}
}
