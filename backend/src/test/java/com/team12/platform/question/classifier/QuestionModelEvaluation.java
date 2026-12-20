package com.team12.platform.question.classifier;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import com.team12.platform.question.classifier.QuestionRuleClassifier.Decision;

import tools.jackson.databind.json.JsonMapper;

final class QuestionModelEvaluation {
	private static final JsonMapper JSON = JsonMapper.builder().build();
	static final String GMS = "https://gms.ssafy.io/gmsapi/api.openai.com/v1";
	private static final List<QuestionMatchPolicy> POLICIES = List.of(QuestionMatchPolicy.BASELINE,
		new QuestionMatchPolicy(0.75, 0.70, 0.03), new QuestionMatchPolicy(0.85, 0.70, 0.03),
		new QuestionMatchPolicy(0.80, 0.70, 0.05), new QuestionMatchPolicy(0.80, 0.80, 0.03));

	private QuestionModelEvaluation() {
		// 평가 명령에서만 실행한다.
	}

	public static void main(String[] args) throws Exception {
		var output = Path.of(args[1]);
		Files.createDirectories(output.getParent());
		Files.deleteIfExists(output);
		var dataset = JSON.readValue(Path.of(args[0]).toFile(), Dataset.class);
		Report report;
		if (args.length == 3 && "gms".equals(args[2])) {
			String key = System.getenv("GMS_KEY");
			if (key == null || key.isBlank()) {
				throw new IllegalStateException("실제 모델 평가에는 GMS_KEY 환경변수가 필요합니다.");
			}
			report = evaluate(dataset, models(GMS, key), "gms");
		} else {
			try (var server = new GmsTestServer()) {
				report = evaluate(dataset, models(server.baseUrl(), "test"), "simulation");
			}
		}
		JSON.writeValue(output.toFile(), report);
	}

	static GmsQuestionModels models(String url, String key) {
		var config = new GmsModelConfiguration();
		return new GmsQuestionModels(config.gmsChatModel(url, key), config.gmsEmbeddingModel(url, key));
	}

	static Report evaluate(Dataset dataset, GmsQuestionModels models, String mode) {
		var rules = new QuestionRuleClassifier();
		Map<String, String> texts = new LinkedHashMap<>();
		Map<String, Boolean> decisions = new LinkedHashMap<>();
		List<String> ambiguous = new ArrayList<>();
		for (Chat chat : dataset.chats()) {
			if (texts.putIfAbsent(chat.id(), chat.text()) != null) {
				throw new IllegalArgumentException("채팅 ID가 중복됐습니다.");
			}
			var decision = rules.classify(chat.text());
			if (decision == Decision.AMBIGUOUS) {
				ambiguous.add(chat.id());
			} else {
				decisions.put(chat.id(), decision == Decision.QUESTION);
			}
		}

		// 군집 품질은 앞 단계의 오판에 가려지지 않게 같은 질문 표본으로 독립 평가한다.
		var ids = new LinkedHashSet<String>();
		for (GroupCase sample : dataset.groupCases()) {
			ids.add(sample.chatId());
			ids.addAll(sample.candidateIds());
			if (sample.memberIds() != null) {
				if (!sample.candidateIds().containsAll(sample.memberIds().keySet())) {
					throw new IllegalArgumentException("묶음에 없는 대표 질문입니다.");
				}
				for (var members : sample.memberIds().values()) {
					if (members.contains(sample.chatId())) {
						throw new IllegalArgumentException("편입할 질문은 기존 묶음에 포함할 수 없습니다.");
					}
					ids.addAll(members);
				}
			}
		}
		if (!texts.keySet().containsAll(ids)) {
			throw new IllegalArgumentException("군집 표본에 없는 채팅 ID가 있습니다.");
		}
		List<Call> calls = new ArrayList<>();
		decisions.putAll(predict(ambiguous, texts, "LLM", calls,
			input -> models.classify(input, QuestionClassificationBatchService.LLM_CALL_LIMIT)));
		var vectors = predict(List.copyOf(ids), texts, "EMBEDDING", calls,
			input -> models.embed(input, QuestionClassificationBatchService.EMBEDDING_CALL_LIMIT));
		var questions = dataset.chats().stream().map(c -> new Prediction(c.id(), decisions.get(c.id()))).toList();
		List<Comparison> comparisons = new ArrayList<>();
		for (var policy : POLICIES) {
			var placements = dataset.groupCases().stream().map(c -> place(c, vectors, policy)).toList();
			comparisons.add(new Comparison(policy, placements));
		}
		return new Report(mode, GmsQuestionModels.CHAT_MODEL, GmsQuestionModels.DEFAULT_PROFILE.getModel(), calls,
			questions, comparisons, dataset.groupCases().stream().map(c -> runtime(c, vectors, texts)).toList());
	}

	private static <T> Map<String, T> predict(List<String> ids, Map<String, String> texts, String stage,
		List<Call> calls, Function<List<String>, List<T>> model) {
		Map<String, T> results = new LinkedHashMap<>();
		int limit = GmsQuestionModels.MAX_BATCH_SIZE;
		for (int i = 0; i < ids.size(); i += limit) {
			var batch = ids.subList(i, Math.min(ids.size(), i + limit));
			var input = batch.stream().map(texts::get).toList();
			long start = System.nanoTime();
			var outputs = model.apply(input);
			calls.add(new Call(stage, batch.size(), (System.nanoTime() - start) / 1_000_000.0));
			for (int j = 0; j < batch.size(); j++) {
				results.put(batch.get(j), outputs.get(j));
			}
		}
		return results;
	}

	static Placement place(GroupCase sample, Map<String, float[]> vectors, QuestionMatchPolicy policy) {
		var matches = ranked(sample, vectors);
		if (matches.isEmpty()) {
			return new Placement(sample.id(), null);
		}
		var best = matches.getFirst();
		Double second = matches.size() >= 2 ? matches.get(1).score() : null;
		boolean attach = policy.accepts(best.score(), best.anchor(), second);
		return new Placement(sample.id(), attach ? best.id() : null);
	}

	static Placement runtime(GroupCase sample, Map<String, float[]> vectors, Map<String, String> texts) {
		var matches = ranked(sample, vectors);
		var candidates = new ArrayList<QuestionGroupMatcher.Match>();
		for (var match : matches) {
			// 표본은 문자열 ID를 쓰므로 이 비교 안에서만 유효한 순번으로 매핑한다.
			candidates.add(new QuestionGroupMatcher.Match(candidates.size(), match.score(), match.anchor(),
				texts.get(match.id())));
		}
		var selected = QuestionGroupMatcher.choose(texts.get(sample.chatId()), candidates);
		return new Placement(sample.id(), selected == null ? null : matches.get(Math.toIntExact(selected.id())).id());
	}

	private static List<Match> ranked(GroupCase sample, Map<String, float[]> vectors) {
		return sample.candidateIds().stream()
			.filter(id -> sample.closedCandidateIds() == null || !sample.closedCandidateIds().contains(id))
			.map(id -> {
				var target = vectors.get(sample.chatId());
				double anchor = cosine(target, vectors.get(id));
				double best = anchor;
				if (sample.memberIds() != null) {
					for (String member : sample.memberIds().getOrDefault(id, List.of())) {
						best = Math.max(best, cosine(target, vectors.get(member)));
					}
				}
				return new Match(id, best, anchor);
			})
			.sorted(Comparator.comparingDouble(Match::score).reversed()).limit(4).toList();
	}

	static double cosine(float[] left, float[] right) {
		double dot = 0;
		double aa = 0;
		double bb = 0;
		for (int i = 0; i < left.length; i++) {
			dot += (double)left[i] * right[i];
			aa += (double)left[i] * left[i];
			bb += (double)right[i] * right[i];
		}
		return dot / Math.sqrt(aa * bb);
	}

	record Dataset(List<Chat> chats, List<GroupCase> groupCases) {
	}

	record Chat(String id, String text, boolean isQuestion) {
	}

	record GroupCase(String id, String chatId, List<String> candidateIds, List<String> validAnchorIds,
		List<String> closedCandidateIds, String note, Map<String, List<String>> memberIds) {
	}

	record Call(String stage, int size, double latencyMs) {
	}

	record Prediction(String id, boolean isQuestion) {
	}

	private record Match(String id, double score, double anchor) {
	}

	record Placement(String id, String attachTo) {
	}

	record Comparison(QuestionMatchPolicy policy, List<Placement> placements) {
	}

	record Report(String mode, String chatModel, String embeddingModel, List<Call> calls,
		List<Prediction> questions, List<Comparison> comparisons, List<Placement> runtimePlacements) {
	}
}
