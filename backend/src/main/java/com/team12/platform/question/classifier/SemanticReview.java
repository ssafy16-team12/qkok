package com.team12.platform.question.classifier;

import java.util.List;
import java.util.Optional;

/** 규칙으로 확정하지 못한 질문과 같은 행사의 편입 가능한 대표 질문 스냅샷. */
record SemanticReview(Question question, List<Question> candidates) {
	SemanticReview {
		candidates = List.copyOf(candidates);
		if (candidates.isEmpty() || candidates.size() > 3
			|| candidates.stream().anyMatch(c -> c.roomId() != question.roomId() || c.id() == question.id())
			|| candidates.stream().map(Question::id).distinct().count() != candidates.size()) {
			throw new IllegalArgumentException("같은 행사의 서로 다른 대표 질문 1~3건이 필요합니다.");
		}
	}

	record Question(long roomId, long id, long version, String text) {
		Question {
			if (text == null || text.isBlank()) {
				throw new IllegalArgumentException("질문 내용이 필요합니다.");
			}
		}

		@Override
		public String toString() {
			return "Question[id=" + id + ", version=" + version + "]";
		}
	}

	record Decision(SemanticReview request, Optional<Question> selected) {
		Decision {
			if (selected.isPresent() && !request.candidates.contains(selected.get())) {
				throw new IllegalArgumentException("요청 후보에 포함된 대표 질문만 선택할 수 있습니다.");
			}
		}

		boolean covers(SemanticReview current) {
			return request.question.equals(current.question) && request.candidates.containsAll(current.candidates)
				&& selected.map(current.candidates::contains).orElse(true);
		}

		Optional<Question> selectedFor(SemanticReview current) {
			if (!covers(current)) {
				return Optional.empty();
			}
			return selected;
		}
	}
}
