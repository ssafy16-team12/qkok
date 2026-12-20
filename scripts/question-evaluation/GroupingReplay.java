package com.team12.platform.question.classifier;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import com.team12.platform.question.classifier.QuestionGroupMatcher.Match;

/** 고정된 합성 질문과 GMS 점수를 사용한다. 네트워크와 API 키가 필요 없다. */
public class GroupingReplay {
	private enum Policy {
		BEFORE, LOWER_ONLY, CURRENT;

		Match choose(String question, List<Match> ranked) {
			if (this == CURRENT) {
				return QuestionGroupMatcher.choose(question, ranked);
			}
			var best = ranked.getFirst();
			return best.score() >= (this == BEFORE ? 0.80 : 0.55)
				&& best.representativeScore() >= (this == BEFORE ? 0.70 : 0.50)
				&& best.score() - ranked.get(1).score() >= 0.03 ? best : null;
		}
	}

	public static void main(String[] args) throws IOException {
		var lines = Files.readAllLines(Path.of(args[0]));
		for (String split : List.of("tune", "holdout", "fresh")) {
			var rows = lines.stream().filter(line -> line.startsWith(split + "\t"))
				.map(line -> line.split("\t")).toList();
			for (var policy : Policy.values()) {
				replay(split, rows, policy);
			}
		}
	}

	private static void replay(String split, List<String[]> rows, Policy policy) {
		int correct = 0;
		int wrong = 0;
		int falseJoinWithoutTarget = 0;
		for (int i = 0; i < rows.size(); i++) {
			var row = rows.get(i);
			if (Integer.parseInt(row[1]) != i) {
				throw new IllegalArgumentException("표본 순서가 달라졌습니다.");
			}
			if (i % 3 == 0) {
				continue;
			}
			int target = i - i % 3;
			for (boolean present : List.of(true, false)) {
				var ranked = Arrays.stream(row, 3, row.length).map(field -> candidate(rows, field))
					.filter(match -> present || match.id() != target).limit(4).toList();
				var match = policy.choose(row[2], ranked);
				if (match == null) {
					continue;
				}
				if (match.id() == target) {
					correct++;
				} else {
					wrong++;
					if (!present) {
						falseJoinWithoutTarget++;
					}
				}
			}
		}
		System.out.printf("%s %s correct=%d/%d wrong=%d wrongAbsent=%d%n",
			split, policy, correct, rows.size() / 3 * 2, wrong, falseJoinWithoutTarget);
	}

	private static Match candidate(List<String[]> rows, String field) {
		var scores = field.split(",");
		int id = Integer.parseInt(scores[0]);
		return new Match(id, Double.parseDouble(scores[1]), Double.valueOf(scores[2]), rows.get(id)[2]);
	}
}
