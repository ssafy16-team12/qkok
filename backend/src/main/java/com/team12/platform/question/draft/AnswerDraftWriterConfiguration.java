package com.team12.platform.question.draft;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

/** GMS가 켜져 있으면 GMS(local 개발 중에도 실제 초안 확인), 아니면 local은 대역, 둘 다 아니면 항상 실패하는 작성기(요청은 503). */
@Configuration(proxyBeanMethods = false)
@Profile("api")
@ConditionalOnProperty(prefix = "qkok.answer-draft", name = "enabled", havingValue = "true")
class AnswerDraftWriterConfiguration {
	@Bean
	AnswerDraftWriter answerDraftWriter(Environment environment,
		@Value("${qkok.ai.gms.enabled:false}")
		boolean gmsEnabled,
		@Value("${qkok.ai.gms.base-url:}")
		String baseUrl,
		@Value("${qkok.ai.gms.api-key:}")
		String apiKey) {
		if (gmsEnabled) {
			if (apiKey.isBlank()) {
				throw new IllegalStateException("GMS 활성화에는 GMS_KEY가 필요합니다.");
			}
			return new GmsAnswerDraftWriter(baseUrl, apiKey);
		}
		if (environment.acceptsProfiles(Profiles.of("local"))) {
			return new LocalAnswerDraftWriter();
		}
		return new UnavailableWriter();
	}

	private static final class UnavailableWriter implements AnswerDraftWriter {
		@Override
		public String model() {
			return "none";
		}

		@Override
		public String write(String eventTitle, String representativeQuestion, String instruction,
			java.time.Duration timeout) {
			throw new Failure(false);
		}
	}
}
