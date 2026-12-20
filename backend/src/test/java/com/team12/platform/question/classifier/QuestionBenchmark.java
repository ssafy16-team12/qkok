package com.team12.platform.question.classifier;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.function.Function;

import com.team12.platform.question.classifier.QuestionRuleClassifier.Decision;

import tools.jackson.databind.json.JsonMapper;

final class QuestionBenchmark {
	private static final JsonMapper JSON = JsonMapper.builder().build();
	private static final int BATCH = GmsQuestionModels.MAX_BATCH_SIZE;
	static final List<String> MODELS = List.of(GmsQuestionModels.DEFAULT_PROFILE.getModel(), "text-embedding-3-large");

	private QuestionBenchmark() {
		// 평가 전용 진입점
	}

	public static void main(String[] args) throws Exception {
		var path = Path.of(args[1]);
		Files.createDirectories(path.getParent());
		Files.deleteIfExists(path);
		var topics = Arrays.asList(JSON.readValue(Path.of(args[0]).toFile(), Topic[].class));
		Result result;
		if (args.length == 3 && "gms".equals(args[2])) {
			result = run(topics, QuestionModelEvaluation.GMS, System.getenv("GMS_KEY"), "gms");
		} else {
			try (var server = new GmsTestServer()) {
				result = run(topics, server.baseUrl(), "test", "simulation");
			}
		}
		JSON.writeValue(path.toFile(), result);
	}

	static Result run(List<Topic> topics, String url, String key, String mode) throws Exception {
		var config = new GmsModelConfiguration();
		var chat = config.gmsChatModel(url, key);
		var embedding = config.gmsEmbeddingModel(url, key);
		var models = new GmsQuestionModels(chat, embedding);
		var rules = new QuestionRuleClassifier();
		List<String> questions = new ArrayList<>();
		List<String> ambiguous = new ArrayList<>();
		List<Integer> indexes = new ArrayList<>();
		List<Boolean> predictions = new ArrayList<>();
		for (var topic : topics) {
			if (topic.chats().size() != 8) {
				throw new IllegalArgumentException("주제마다 채팅 8개가 필요합니다.");
			}
			questions.addAll(topic.chats().subList(0, 6));
			for (var text : topic.chats()) {
				var decision = rules.classify(text);
				if (decision == Decision.AMBIGUOUS) {
					ambiguous.add(text);
					indexes.add(predictions.size());
				}
				predictions.add(decision == Decision.QUESTION);
			}
		}
		var times = Collections.synchronizedList(new ArrayList<Timing>());
		List<Run> runs = new ArrayList<>();
		List<Callable<Void>> calls = new ArrayList<>();
		var labels = new Boolean[ambiguous.size()];
		for (int i = 0; i < ambiguous.size(); i += BATCH) {
			calls.add(batch("LLM", i, ambiguous, labels, times,
				texts -> models.classify(texts, QuestionClassificationBatchService.LLM_CALL_LIMIT)));
		}
		try (var pool = Executors.newFixedThreadPool(4)) {
			execute(pool, calls);
			for (int i = 0; i < indexes.size(); i++) {
				predictions.set(indexes.get(i), labels[i]);
			}
			// 네 실험에 같은 순서의 입력을 주고, 각 묶음에서 모델과 전처리 순서를 순환한다.
			var clients = new LinkedHashMap<String, GmsQuestionModels>();
			var data = new LinkedHashMap<String, float[][]>();
			for (var name : MODELS) {
				for (boolean normalize : List.of(false, true)) {
					String id = name + (normalize ? "-normalized" : "-base");
					clients.put(id, new GmsQuestionModels(chat, new BenchmarkEmbedding(embedding, name, normalize)));
					data.put(id, new float[questions.size()][]);
				}
			}
			calls.clear();
			var order = new ArrayList<>(clients.keySet());
			for (int i = 0; i < questions.size(); i += BATCH) {
				Collections.rotate(order, 1);
				for (var id : order) {
					calls.add(batch(id, i, questions, data.get(id), times,
						texts -> clients.get(id).embed(texts,
							QuestionClassificationBatchService.EMBEDDING_CALL_LIMIT,
							GmsEmbeddingProfile.forModel(id.substring(0, id.lastIndexOf('-'))))));
				}
			}
			execute(pool, calls);
			data.forEach((id, vectors) -> runs.add(new Run(id, similarities(vectors))));
		}
		return new Result(mode, topics, predictions, indexes, times, runs);
	}

	private static void execute(java.util.concurrent.ExecutorService pool, List<Callable<Void>> calls)
		throws Exception {
		for (int i = 0; i < calls.size(); i += 4) {
			for (var task : pool.invokeAll(calls.subList(i, Math.min(i + 4, calls.size())))) {
				task.get();
			}
		}
	}

	private static <T> Callable<Void> batch(String id, int start, List<String> inputs, T[] out, List<Timing> times,
		Function<List<String>, List<T>> call) {
		var part = inputs.subList(start, Math.min(start + BATCH, inputs.size()));
		return () -> {
			long begin = System.nanoTime();
			int retries = 0;
			while (true) {
				try {
					var results = call.apply(part);
					for (int i = 0; i < part.size(); i++) {
						out[start + i] = results.get(i);
					}
					times.add(new Timing(id, start, part.size(), (System.nanoTime() - begin) / 1_000_000.0, retries));
					return null;
				} catch (AiCallException e) {
					if (retries >= 1 || (e.reason() != AiCallException.Reason.TRANSIENT
						&& e.reason() != AiCallException.Reason.RESPONSE_FORMAT)) {
						throw e;
					}
					retries++;
					Thread.sleep(2000);
				}
			}
		};
	}

	private static double[][] similarities(float[][] vectors) {
		double[][] scores = new double[vectors.length][vectors.length];
		for (int i = 0; i < vectors.length; i++) {
			for (int j = 0; j <= i; j++) {
				scores[i][j] = QuestionModelEvaluation.cosine(vectors[i], vectors[j]);
				scores[j][i] = scores[i][j];
			}
		}
		return scores;
	}

	record Topic(String topic, String split, List<String> chats) {
	}
	record Timing(String id, int start, int size, double ms, int retries) {
	}
	record Run(String id, double[][] scores) {
	}
	record Result(String mode, List<Topic> topics, List<Boolean> predictions, List<Integer> ambiguous,
		List<Timing> times, List<Run> runs) {
	}
}
