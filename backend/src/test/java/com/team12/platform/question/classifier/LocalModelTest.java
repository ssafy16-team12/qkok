package com.team12.platform.question.classifier;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;

class LocalModelTest {
	@Test
	void localChatHasFixedResponse() {
		var model = new LocalModelConfiguration().localChatModel();

		assertThat(model.call("테스트")).isEqualTo("로컬 테스트 응답");
	}

	@Test
	void localEmbeddingHasStableValues() {
		var model = new LocalModelConfiguration().localEmbeddingModel();
		var vector = model.embed("테스트");

		assertThat(vector).hasSize(model.dimensions()).containsExactly(model.embed(new Document("테스트")));
	}
}
