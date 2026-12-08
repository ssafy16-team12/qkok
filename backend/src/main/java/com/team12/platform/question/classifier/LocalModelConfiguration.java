package com.team12.platform.question.classifier;

import java.util.List;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("local & classifier")
public class LocalModelConfiguration {
	@Bean
	ChatModel localChatModel() {
		return prompt -> new ChatResponse(List.of(new Generation(new AssistantMessage("로컬 테스트 응답"))));
	}

	@Bean
	EmbeddingModel localEmbeddingModel() {
		return new LocalEmbeddingModel();
	}
}
