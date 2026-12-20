package com.team12.platform.question.classifier;

import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.OpenAiEmbeddingModel;
import org.springframework.ai.openai.OpenAiEmbeddingOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("classifier & !local")
@ConditionalOnProperty(name = "qkok.ai.gms.enabled", havingValue = "true")
class GmsModelConfiguration {
	@Bean
	ChatModel gmsChatModel(
		@Value("${qkok.ai.gms.base-url}")
		String baseUrl,
		@Value("${qkok.ai.gms.api-key}")
		String apiKey) {
		requireKey(apiKey);
		return OpenAiChatModel.builder()
			.options(
				OpenAiChatOptions.builder().baseUrl(baseUrl).apiKey(apiKey).model(GmsQuestionModels.CHAT_MODEL)
					.maxRetries(0).build())
			.build();
	}

	@Bean
	EmbeddingModel gmsEmbeddingModel(
		@Value("${qkok.ai.gms.base-url}")
		String baseUrl,
		@Value("${qkok.ai.gms.api-key}")
		String apiKey) {
		requireKey(apiKey);
		return OpenAiEmbeddingModel.builder().options(OpenAiEmbeddingOptions.builder()
			.baseUrl(baseUrl).apiKey(apiKey).model(GmsQuestionModels.DEFAULT_PROFILE.getModel()).maxRetries(0).build())
			.build();
	}

	private static void requireKey(String apiKey) {
		if (apiKey.isBlank()) {
			throw new IllegalStateException("GMS 활성화에는 GMS_KEY가 필요합니다.");
		}
	}
}
