package com.team12.platform.question.classifier;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.team12.platform.question.classifier.QuestionRejection.Eligibility;

class QuestionRejectionTest {
	@ParameterizedTest
	@CsvSource({
		"2부는 몇 시에 시작해요?, 2부 시작 시간이 언제인가요?, ALLOW",
		"2부는 몇 시에 시작해요?, 다음 발표 시작 시간이 언제인가요?, BLOCK",
		"2부가 언제 시작하나요?, 3부 시작 시간이 언제인가요?, BLOCK",
		"2부의 시작 시각은 언제인가요?, 2부 종료 시간이 언제인가요?, BLOCK",
		"오늘 2부는 몇 시에 시작해요?, 내일 2부 시작 시간이 언제인가요?, BLOCK",
		"오늘 발표 자료 링크, 오늘 발표 슬라이드 링크, ALLOW",
		"오늘 발표 자료 링크, 방금 보던 발표 자료 다운로드 링크, REVIEW_ONLY",
		"어제 1세션 자료 링크, 1세션 자료 링크, REVIEW_ONLY",
		"내일 발표 자료 링크, 발표 자료 링크, REVIEW_ONLY",
		"오늘 발표 자료 링크, 내일 발표 자료 링크, BLOCK",
		"오늘 발표 자료 링크, 어제 오늘 발표 자료 링크, BLOCK",
		"오늘 1세션 발표 자료 링크, 2세션 발표 자료 링크, BLOCK",
		"오늘 오전 발표 자료 링크, 오후 발표 자료 링크, BLOCK",
		"오늘 발표 자료 링크, 발표 자료 링크 없나요, BLOCK",
		"오늘 신청 방법, 신청 취소 방법, BLOCK",
		"오늘 행사장행 셔틀, 귀가 셔틀, BLOCK",
		"오늘 발표 자료 다운로드, 발표 자료 인쇄본, BLOCK",
		"오늘 발표 자료 링크, 녹화본 링크, BLOCK",
		"오늘 발표 자료 링크, 발표 자료 마감, BLOCK"
	})
	void comparesConditionsInBothDirections(String left, String right, Eligibility expected) {
		var first = QuestionRejection.of(left);
		var second = QuestionRejection.of(right);
		assertThat(first.compare(second)).isEqualTo(expected);
		assertThat(second.compare(first)).isEqualTo(expected);
		if (expected == Eligibility.REVIEW_ONLY) {
			assertThat(QuestionExpression.of(left).conflicts(QuestionExpression.of(right))).isTrue();
		}
	}
}
