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

	@ParameterizedTest
	@CsvSource({
		"온라인 1세션 시작은 몇 시인가요?, 1세션 온라인 시작은 몇 시인가요?",
		"오늘 행사 일정, 오늘 행사 일정 오늘",
		"오전 온라인 2부 시작 시간, 2세션 온라인 오전 시작 시간"
	})
	void comparesIndependentModifiersOnceRegardlessOfOrder(String input, String reference) {
		var match = new Match(1, 1, 1.0, reference);
		assertThat(QuestionGroupMatcher.choose(input, List.of(match))).isEqualTo(match);
	}

	@Test
	void ignoresUrlConditionsButPreservesSessionNumbersInTheQuestion() {
		String text = "발표자료는 어디서 다운로드하나요?";
		var linked = new Match(1, 1, 1.0, text + " https://example.com/123");
		assertThat(QuestionGroupMatcher.choose(text + " https://example.com/456?회차=3", List.of(linked)))
			.isEqualTo(linked);
		var first = new Match(1, 1, 1.0, "1세션 " + text + " www.example.com/123");
		assertThat(QuestionGroupMatcher.choose("2세션 " + text + " www.example.com/123", List.of(first))).isNull();
	}

	@Test
	void ignoresPersonalIdentifiersWithoutChangingTheOriginal() {
		String text = "행사 시작은 몇 시인가요? ";
		String original = text + "010-1234-5678입니다. user123@example.org 123456";
		var linked = new Match(1, 1, 1.0, original);
		String question = text + "010-8765-4321입니다. user456@example.org 987654";
		assertThat(QuestionGroupMatcher.choose(question, List.of(linked))).isEqualTo(linked);
		assertThat(linked.text()).isEqualTo(original);
		assertThat(QuestionExpression.of(question).conditions()).isEmpty();
	}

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
		"1층에서 2층 가는 길, 2층에서 1층 가는 길",
		"오전 1세션 오후 2세션, 오전 2세션 오후 1세션",
		"온라인 1층, 온라인 1세션",
		"행사 시작은 몇 시인가요? 010-1234-5678, 행사 종료는 몇 시인가요? 010-8765-4321",
		"행사 시작은 몇 시인가요? a@example.com, 행사 종료는 몇 시인가요? b@example.com",
		"행사 시작은 몇 시인가요? 123456, 행사 종료는 몇 시인가요? 234567",
		"발표 위치, 발표 시간",
		"오전 입장료, 오후 입장료",
		"본선 결과 언제, 본선 진출 여부 언제",
		"휠체어 좌석 위치, 휠체어 출입구 위치",
		"1.2 버전 설명, 12 버전 설명",
		"2일차 발표 일정, 3일차 발표 일정",
		"2부는 몇 시에 시작해요?, 다음 발표 시작 시간이 언제인가요?",
		"2부는 몇 시에 시작해요?, 3부 시작 시간이 언제인가요?",
		"2부는 몇 시에 시작해요?, 2부 종료 시간이 언제인가요?",
		"2부스 시작 시간, 2부 시작 시간",
		"2부문 시작 시간, 2부 시작 시간",
		"첫 번째 세션 시간, 2부 시작 시간",
		"지하 주차장은 어디로 들어가나요?, 주차장에서 나가는 길이 어디죠?",
		"기념품을 어디서 수령하나요?, 기념품은 누가 받나요?",
		"주차권은 어디서 받나요?, 주차권은 어떻게 받아요?",
		"발표 들으려면 어디로 가나요?, 발표 자료 어디서 다운받나요?",
		"집에 갈 때 셔틀버스 위치, 행사장 가는 셔틀 위치",
		"신청 방법, 신청 자격",
		"참가비 얼마인가요?, 참가비 결제 방법은?",
		"추첨 쿠폰은 언제 받나요?, 추첨 쿠폰 어디서 받나요?",
		"현장 접수 시작 시간, 온라인 접수 시작 시간",
		"어린이 참가비가 얼마인가요?, 성인 참가비가 얼마인가요?",
		"1 2 버전, 12 버전"
	})
	void rejectsIncompatibleAnswersEvenWithHighScores(String input, String reference) {
		assertThat(QuestionGroupMatcher.choose(input, List.of(new Match(1, 0.98, 0.97, reference)))).isNull();
	}

	@ParameterizedTest
	@CsvSource({
		"2부는 몇 시에 시작해요?, 2부 시작 시간이 언제인가요?",
		"2부 시작 시간이 언제인가요?, 2부가 언제 시작하나요?",
		"2부의 시작 시각이 궁금해요?, 2세션은 몇 시에 시작하나요?",
		"오후 2 부도 몇 시에 종료하나요?, 오후 2세션 종료 시간",
		"첫 번째 세션은 몇 시에 시작하나요?, １부 언제 시작해요?",
		"물품 보관소 위치, 가방을 어디에 맡기죠?",
		"참여 비용은 얼마인가요?, 참가비가 궁금합니다",
		"현장 등록 마감은 언제인가요?, 현장 접수 종료 시각이 궁금해요"
	})
	void acceptsCanonicalTopicAndIntentOnlyWithEnoughEvidence(String input, String reference) {
		var exact = new Match(1, 0.45, 0.45, reference);
		assertThat(QuestionGroupMatcher.choose(input, List.of(exact))).isEqualTo(exact);
		assertThat(QuestionGroupMatcher.choose(input, List.of(new Match(1, 0.54, 0.44, reference)))).isNull();
		assertThat(QuestionGroupMatcher.choose(input, List.of(exact, new Match(2, 0.44, 0.44, reference)))).isNull();
	}

	@Test
	void requiresStrongEvidenceEvenWhenReceiptInstructionsCanCoverLocationAndMethod() {
		var input = "당첨 쿠폰은 어디서 받나요?";
		var reference = "당첨되었는데 쿠폰을 어떻게 받아요?";
		var strong = new Match(1, 0.81, 0.81, reference);
		assertThat(QuestionGroupMatcher.choose(input, List.of(strong))).isEqualTo(strong);
		assertThat(QuestionGroupMatcher.choose(input, List.of(new Match(1, 0.79, 0.79, reference)))).isNull();
		assertThat(QuestionGroupMatcher.choose(input, List.of(new Match(1, 0.92, 0.92, "쿠폰 신청 방법")))).isNull();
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
