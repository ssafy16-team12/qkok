package com.team12.platform.question.classifier;

record QuestionMatchPolicy(double similarity, double representative, double margin) {
	static final QuestionMatchPolicy BASELINE = new QuestionMatchPolicy(0.80, 0.70, 0.03);

	boolean accepts(double best, Double anchor, Double second) {
		return best >= similarity && anchor != null && anchor >= representative
			&& (second == null || best - second >= margin);
	}
}
