package com.team12.platform.question.classifier;

import java.util.regex.Pattern;

import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.ai.openai.OpenAiEmbeddingOptions;

/** 운영 마스킹을 거친 입력만 받고 모델명과 정규화 여부만 바꾼다. */
record BenchmarkEmbedding(EmbeddingModel delegate, String model, boolean normalize) implements EmbeddingModel {
	private static final Pattern PREFIX = Pattern.compile("^(?:(?:혹시|저기요|실례지만|안녕하세요|진행자님|질문입니다)[ ,!?.]+)+");
	private static final Pattern END = Pattern.compile("[ !?.~…]+$");
	private static final Pattern REQUEST = Pattern
		.compile("(?:\\s*(?:좀\\s*)?(?:알려\\s*주세요|안내\\s*부탁(?:합니다|드립니다|해요)|부탁(?:합니다|드립니다|해요)|궁금(?:합니다|해요)))$");

	static String normalize(String input) {
		String text = END.matcher(input.strip()).replaceFirst("");
		text = PREFIX.matcher(text).replaceFirst("");
		text = REQUEST.matcher(text).replaceFirst("").strip();
		// 언제·어디·비용을 구분하고 오늘·다음·취소·부정 표현 등은 그대로 둔다.
		text = text.replaceAll("몇\\s*시", "몇 시").replaceAll("\\s+", " ");
		if (text.isBlank()) {
			return input;
		}
		if (text.matches(".*(언제|몇 시|시각|시점|일정|시간).*")) {
			return "시간 " + text;
		}
		if (text.matches(".*(어디|장소|위치|주소).*")) {
			return "장소 " + text;
		}
		if (text.matches(".*(비용|가격|요금|얼마).*")) {
			return "비용 " + text;
		}
		return text;
	}

	@Override
	public EmbeddingResponse call(EmbeddingRequest request) {
		var inputs = request.getInstructions();
		var options = OpenAiEmbeddingOptions.builder().model(model)
			.dimensions(GmsQuestionModels.EMBEDDING_DIMENSIONS)
			.encodingFormat(OpenAiEmbeddingOptions.EncodingFormat.FLOAT)
			.timeout(QuestionClassificationBatchService.EMBEDDING_CALL_LIMIT).build();
		return delegate.call(new EmbeddingRequest(
			normalize ? inputs.stream().map(BenchmarkEmbedding::normalize).toList() : inputs, options));
	}

	@Override
	public float[] embed(Document document) {
		throw new UnsupportedOperationException();
	}
}
