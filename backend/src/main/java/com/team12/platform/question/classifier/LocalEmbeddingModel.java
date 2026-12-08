package com.team12.platform.question.classifier;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;

class LocalEmbeddingModel implements EmbeddingModel {
	private static final int DIMENSIONS = 16;

	@Override
	public EmbeddingResponse call(EmbeddingRequest request) {
		List<Embedding> embeddings = new ArrayList<>();
		for (String text : request.getInstructions()) {
			embeddings.add(new Embedding(vectorFor(text), embeddings.size()));
		}
		return new EmbeddingResponse(embeddings);
	}

	@Override
	public float[] embed(Document document) {
		return vectorFor(document.getText());
	}

	@Override
	public int dimensions() {
		return DIMENSIONS;
	}

	private float[] vectorFor(String text) {
		Random random = new Random(text.hashCode());
		float[] vector = new float[DIMENSIONS];
		for (int index = 0; index < vector.length; index++) {
			vector[index] = random.nextFloat();
		}
		return vector;
	}
}
