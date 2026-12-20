package com.team12.platform.question.classifier;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.ai.openai.OpenAiEmbeddingOptions;

import tools.jackson.databind.json.JsonMapper;

/** 합성 질문만 대상으로 운영 마스킹과 응답 검증을 거쳐 모델별 벡터를 한 번 수집한다. */
final class WorkerEmbeddings {
	private static final String GMS = "https://gms.ssafy.io/gmsapi/api.openai.com/v1";
	private static final Duration TIMEOUT = Duration.ofSeconds(10);
	private static final int BATCH = GmsQuestionModels.MAX_BATCH_SIZE;
	static final List<String> MODELS = List.of("text-embedding-3-small", "text-embedding-3-large");
	static final JsonMapper JSON = JsonMapper.builder().build();

	private WorkerEmbeddings() {
		// 실행 전용
	}

	public static void main(String[] args) throws IOException {
		var texts = readQuestions(Path.of(args[0]));
		var output = Path.of(args[1]);
		Files.createDirectories(output);
		if ("gms".equals(args[2])) {
			collect(texts, output, GMS, System.getenv().getOrDefault("GMS_KEY", ""), "gms");
		} else {
			try (var server = new GmsTestServer()) {
				collect(texts, output, server.baseUrl(), "test", "simulation");
			}
		}
	}

	static List<String> readQuestions(Path path) throws IOException {
		// 원본 표본의 후보·점수는 읽지 않는다. 물음표가 있는 질문만 사용해 GPT 판별과 분리한다.
		var texts = new ArrayList<String>();
		int expected = 0;
		String split = "";
		var lines = Files.readAllLines(path);
		for (var line : lines.subList(1, lines.size())) {
			var fields = line.split("\t", 4);
			if (!split.equals(fields[0])) {
				if (expected % 3 != 0) {
					throw new IllegalArgumentException("정답 묶음이 잘렸습니다.");
				}
				split = fields[0];
				expected = 0;
			}
			if (Integer.parseInt(fields[1]) != expected || fields[2].isBlank()) {
				throw new IllegalArgumentException("표본 순번이나 질문이 올바르지 않습니다.");
			}
			texts.add(fields[2].replaceFirst("[?]+$", "") + "?");
			expected++;
		}
		if (texts.isEmpty() || texts.size() % 3 != 0) {
			throw new IllegalArgumentException("표본은 세 문장씩 구성해야 합니다.");
		}
		return List.copyOf(texts);
	}

	private static void collect(List<String> texts, Path output, String url, String key, String mode) {
		var config = new GmsModelConfiguration();
		var chat = config.gmsChatModel(url, key);
		var delegate = config.gmsEmbeddingModel(url, key);
		var runs = new ArrayList<Run>();
		for (String name : MODELS) {
			var client = new GmsQuestionModels(chat, new ModelOverride(delegate, name));
			runs.add(new Run(client, new Sample(mode, name, texts, new ArrayList<>(), new ArrayList<>())));
		}
		for (int offset = 0; offset < texts.size(); offset += BATCH) {
			var batch = texts.subList(offset, Math.min(offset + BATCH, texts.size()));
			Collections.reverse(runs);
			for (var run : runs) {
				long start = System.nanoTime();
				var vectors = run.client().embed(batch, TIMEOUT);
				run.sample().milliseconds().add(Duration.ofNanos(System.nanoTime() - start).toMillis());
				run.sample().vectors().addAll(vectors);
			}
		}
		for (var run : runs) {
			var sample = run.sample();
			JSON.writeValue(output.resolve(sample.model() + ".json").toFile(), sample);
			System.out.printf("%s %s calls=%d p95Ms=%d%n", mode, sample.model(), sample.milliseconds().size(),
				sample.p95());
		}
	}

	record Sample(String mode, String model, List<String> texts, List<float[]> vectors, List<Long> milliseconds) {
		long p95() {
			return milliseconds.stream().sorted().toList().get((int)Math.ceil(milliseconds.size() * 0.95) - 1);
		}
	}

	private record Run(GmsQuestionModels client, Sample sample) {
	}

	private record ModelOverride(EmbeddingModel delegate, String model) implements EmbeddingModel {
		@Override
		public EmbeddingResponse call(EmbeddingRequest request) {
			var options = OpenAiEmbeddingOptions.builder().model(model).timeout(TIMEOUT)
				.dimensions(GmsQuestionModels.EMBEDDING_DIMENSIONS)
				.encodingFormat(OpenAiEmbeddingOptions.EncodingFormat.FLOAT).build();
			return delegate.call(new EmbeddingRequest(request.getInstructions(), options));
		}

		@Override
		public float[] embed(Document document) {
			throw new UnsupportedOperationException();
		}
	}
}
