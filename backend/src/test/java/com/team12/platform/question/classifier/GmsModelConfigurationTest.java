package com.team12.platform.question.classifier;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class GmsModelConfigurationTest {
	private final ApplicationContextRunner context = new ApplicationContextRunner()
		.withUserConfiguration(GmsModelConfiguration.class, GmsQuestionModels.class, SemanticReviewService.class)
		.withPropertyValues("qkok.ai.gms.base-url=http://127.0.0.1:1/v1", "qkok.ai.gms.api-key=test-key");

	@Test
	void loadsModelsOnlyForEnabledClassifier() {
		context.withPropertyValues("spring.profiles.active=classifier", "qkok.ai.gms.enabled=true")
			.run(app -> {
				assertThat(app).hasSingleBean(SemanticReviewService.class);
				assertThat(app).hasSingleBean(ChatModel.class);
				assertThat(app).hasSingleBean(EmbeddingModel.class);
			});
	}

	@Test
	void skipsSemanticReviewWhenGmsIsOff() {
		context.withPropertyValues("spring.profiles.active=classifier")
			.run(app -> assertThat(app).doesNotHaveBean(SemanticReviewService.class));
	}

	@ParameterizedTest
	@ValueSource(strings = {"api", "chat", "persister", "local,classifier"})
	void skipsOtherRolesEvenWhenEnabled(String profile) {
		context.withPropertyValues("spring.profiles.active=" + profile, "qkok.ai.gms.enabled=true")
			.run(app -> {
				assertThat(app).doesNotHaveBean(SemanticReviewService.class);
				assertThat(app).doesNotHaveBean(ChatModel.class);
				assertThat(app).doesNotHaveBean(EmbeddingModel.class);
			});
	}

	@Test
	void rejectsMissingKeyWhenGmsIsEnabled() {
		context.withPropertyValues("spring.profiles.active=classifier", "qkok.ai.gms.enabled=true",
			"qkok.ai.gms.api-key=")
			.run(app -> assertThat(app.getStartupFailure())
				.hasRootCauseMessage("GMS 활성화에는 GMS_KEY가 필요합니다."));
	}
}
