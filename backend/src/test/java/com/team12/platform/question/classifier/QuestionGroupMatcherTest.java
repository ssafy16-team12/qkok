package com.team12.platform.question.classifier;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.team12.platform.question.classifier.QuestionGroupMatcher.Match;

class QuestionGroupMatcherTest {
	private static final String TARGET = "발표는 몇 분 동안 하나요?";
	private static final Match SAME = new Match(1, 0.62, 0.56, "발표 시간 길이 알려주세요");
	private static final Match END = new Match(2, 0.92, 0.88, "발표 종료는 언제인가요?");

	@Test
	void requiresBothScoresAndSharedSubjectToRelaxCutoffs() {
		assertThat(QuestionGroupMatcher.choose(TARGET, List.of(END, SAME))).isEqualTo(SAME);
		assertThat(QuestionGroupMatcher.choose("공연은 몇 분인가요?", List.of(SAME))).isNull();
		assertThat(QuestionGroupMatcher.choose(TARGET, List.of(new Match(1, 0.59, 0.58, SAME.text())))).isNull();
		assertThat(QuestionGroupMatcher.choose(TARGET, List.of(new Match(1, 0.78, 0.54, SAME.text())))).isNull();
		assertThat(QuestionGroupMatcher.choose("발표 문의", List.of(SAME))).isNull();
	}

	@ParameterizedTest
	@CsvSource({
		"발표 시작 시간, 발표 종료 시간",
		"발표 위치, 발표 시간",
		"오전 입장료, 오후 입장료",
		"본선 결과 언제, 본선 진출 여부 언제",
		"휠체어 좌석 위치, 휠체어 출입구 위치",
		"1.2 버전 설명, 12 버전 설명",
		"2일차 발표 일정, 3일차 발표 일정"
	})
	void rejectsIncompatibleAnswersEvenWithHighScores(String input, String reference) {
		assertThat(QuestionGroupMatcher.choose(input, List.of(new Match(1, 0.98, 0.97, reference)))).isNull();
	}

	@Test
	void protectsAmbiguousBoundaryAndRejectsMissingRepresentative() {
		var close = new Match(3, 0.61, 0.57, TARGET);
		var start = new Match(4, 0.9, 0.8, "발표 시작 시간");
		assertThat(QuestionGroupMatcher.choose(TARGET, List.of(SAME, close))).isNull();
		assertThat(QuestionGroupMatcher.choose(TARGET, List.of(END, start, SAME, close))).isNull();
		assertThat(QuestionGroupMatcher.choose(TARGET, List.of(new Match(1, 0.92, null, null), SAME))).isNull();
		assertThat(QuestionGroupMatcher.choose(TARGET, List.of())).isNull();
	}
}
