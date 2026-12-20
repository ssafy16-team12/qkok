package com.team12.platform.question.classifier;

import java.util.List;

/** 유사도 순 상위 세 묶음에서 답변 조건과 대표 질문까지 확인한다. */
final class QuestionGroupMatcher {
	private QuestionGroupMatcher() {
		// 정렬된 후보에 대한 판정만 담당한다.
	}

	static Match choose(String question, List<Match> matches) {
		var request = QuestionExpression.of(question);
		Match best = null;
		for (int index = 0; index < matches.size(); index++) {
			var candidate = matches.get(index);
			// 네 번째는 마지막 후보와의 격차 확인용이다. 더 깊은 순위로 내려가지 않는다.
			if (index == 3) {
				return separated(best, candidate);
			}
			if (candidate.representativeScore() == null || candidate.text() == null) {
				return null;
			}
			var reference = QuestionExpression.of(candidate.text());
			if (request.conflicts(reference)) {
				continue;
			}
			if (best != null) {
				return separated(best, candidate);
			}
			boolean strong = candidate.score() >= 0.80 && candidate.representativeScore() >= 0.70;
			boolean supported = candidate.score() >= 0.60 && candidate.representativeScore() >= 0.55
				&& request.supports(reference);
			// 같은 대상과 질문 유형을 명시한 경우에도 대표 자체와의 유사도를 확인한다.
			boolean specific = candidate.score() >= 0.45 && candidate.representativeScore() >= 0.45
				&& request.sameTopicAndIntent(reference);
			if (!strong && !supported && !specific) {
				return null;
			}
			best = candidate;
		}
		return best;
	}

	private static Match separated(Match best, Match runnerUp) {
		return best != null && best.score() - runnerUp.score() >= 0.03 ? best : null;
	}

	record Match(long id, double score, Double representativeScore, String text) {
	}

}
