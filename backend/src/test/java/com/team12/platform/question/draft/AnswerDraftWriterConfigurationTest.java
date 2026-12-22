package com.team12.platform.question.draft;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class AnswerDraftWriterConfigurationTest {
	private static final String BASE_URL = "https://gms.example/v1";
	private final AnswerDraftWriterConfiguration configuration = new AnswerDraftWriterConfiguration();

	@Test
	void usesGmsWhenEnabledEvenInLocalProfile() {
		var writer = configuration.answerDraftWriter(environment("local"), true, BASE_URL, "key");

		assertThat(writer).isInstanceOf(GmsAnswerDraftWriter.class);
	}

	@Test
	void fallsBackToLocalStubWithoutGms() {
		var writer = configuration.answerDraftWriter(environment("local"), false, BASE_URL, "");

		assertThat(writer).isInstanceOf(LocalAnswerDraftWriter.class);
	}

	@Test
	void failsEveryRequestWithoutGmsOutsideLocal() {
		var writer = configuration.answerDraftWriter(environment(), false, BASE_URL, "");

		assertThatThrownBy(() -> writer.write("행사", "질문", "", Duration.ofSeconds(1)))
			.isInstanceOfSatisfying(AnswerDraftWriter.Failure.class,
				failure -> assertThat(failure.timedOut()).isFalse());
	}

	@Test
	void refusesToStartWhenGmsIsEnabledWithoutKey() {
		assertThatThrownBy(() -> configuration.answerDraftWriter(environment("local"), true, BASE_URL, " "))
			.isInstanceOf(IllegalStateException.class);
	}

	private static MockEnvironment environment(String... profiles) {
		var environment = new MockEnvironment();
		environment.setActiveProfiles(profiles);
		return environment;
	}
}
