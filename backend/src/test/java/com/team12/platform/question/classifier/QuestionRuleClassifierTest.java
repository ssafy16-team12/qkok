package com.team12.platform.question.classifier;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.team12.platform.question.classifier.QuestionRuleClassifier.Decision;

class QuestionRuleClassifierTest {
	private final QuestionRuleClassifier classifier = new QuestionRuleClassifier();

	@ParameterizedTest
	@ValueSource(strings = {
		"받고 싶어요", "케이크 응모!", "응모합니다", "저도 응모요", "저요 저요", "오늘 발표 기대돼요", "소리 잘 들려요",
		"화면 잘 보여요", "잘 보고 있습니다", "다들 반가워요", "집중하고 있어요", "저 왔어요", "와 신기하다",
		"오늘도 감사합니다", "오늘 사람 많네요", "안녕하세요!", "오 대박", "굿굿", "재밌네요", "좋아요",
		"화이팅!", "ㅋㅋㅋ", "박수 👏", "응모!", "저요!", "저도　케이크 응모합니다！！🎂", "저요 저요 ㅋㅋ",
		"저도 쿠폰 받고 싶어요 🙋🏻‍♀️", "오늘 발표도 기대됩니다~", "소리가 잘 들립니다.", "화면이 잘 보여요 ㅎㅎ"
	})
	void dropsStandaloneEntriesAndAudienceReactionsBeforeModelCalls(String text) {
		assertThat(classifier.classify(text)).isEqualTo(Decision.DROP);
	}

	@ParameterizedTest
	@ValueSource(strings = {"소리 잘 들려요？", "화면 잘 보여요❓", "저도 응모요❔", "저도 응모할 수 있나요", "응모는 언제까지인가요?", "받고 싶어요?"})
	void keepsExplicitQuestionsEvenWhenTheyLookLikeReactions(String text) {
		assertThat(classifier.classify(text)).isEqualTo(Decision.QUESTION);
	}

	@ParameterizedTest
	@ValueSource(strings = {
		"발표 자료 받고 싶어요", "응모 방법 알려주세요", "소리 잘 들려요, 화면도 공유해 주세요",
		"저도 응모요. 추첨 시간이 궁금해요", "소리가 작아요 좀 키워 주세요", "케이크 응모 조건",
		"오늘 발표 기대돼요. 자료도 부탁드려요", "질문도 받고 싶어요", "저도 링크 받고 싶어요"
	})
	void sendsRequestsAndMixedMessagesForReview(String text) {
		assertThat(classifier.classify(text)).isEqualTo(Decision.AMBIGUOUS);
	}

	@ParameterizedTest
	@ValueSource(strings = {
		"왜?", "네？", "3?", "지금 시작? 알려주세요", "시작하나요", "큐콕인가요!",
		"입장됩니까", "할까요🙂", "언제 시작하나요 https://example.test/guide"
	})
	void recognizesQuestionMarksAndInterrogativeEndings(String text) {
		assertThat(classifier.classify(text)).isEqualTo(Decision.QUESTION);
	}

	@ParameterizedTest
	@ValueSource(strings = {
		"언제", "어디서", "뭐", "왜요", "몇시", "주세요", "해줘", "부탁해", "가나다라마",
		"행사 일정 확인", "링크확인요 https://example.test/event?room=7", "𐐀𐐀𐐀𐐀𐐀"
	})
	void keepsQuestionWordsRequestsAndLongerMessagesAsCandidates(String text) {
		assertThat(classifier.classify(text)).isEqualTo(Decision.AMBIGUOUS);
	}

	@ParameterizedTest
	@ValueSource(strings = {"몇시에", "몇 시에", "어디에", "어디에서", "누구야", "얼마예요", "무엇을"})
	void keepsShortInterrogativesWithParticlesOrEndings(String text) {
		assertThat(classifier.classify(text)).isEqualTo(Decision.AMBIGUOUS);
	}

	@ParameterizedTest
	@ValueSource(strings = {
		"https://en.wikipedia.org/wiki/Java_(programming_language)?oldid=123",
		"https://example.test/search?q=(test)",
		"www.example.test/a(b(c))?q=1",
		"(https://example.test/a(b(c))?q=1)",
		"https://example.test/a)b?x=1"
	})
	void dropsUrlOnlyMessagesContainingParentheses(String text) {
		assertThat(classifier.classify(text)).isEqualTo(Decision.DROP);
	}

	@ParameterizedTest
	@ValueSource(strings = {
		"(https://example.test/a(b(c))?q=1)언제",
		"( https://example.test/search?q=(test))왜"
	})
	void keepsChatTextImmediatelyAfterWrappedUrls(String text) {
		assertThat(classifier.classify(text)).isEqualTo(Decision.AMBIGUOUS);
	}

	@ParameterizedTest
	@ValueSource(strings = {
		"", "　\t", "!!!", "???", "ㅋㅋㅋ", "ㅎㅎ？", "ᄏᄏᄏᄏᄏ", "🎉🎉🎉🎉🎉", "ㅋㅋ! ㅠㅠ",
		"네", "언니", "언제나", "누구나", "가나다라", "𐐀𐐀𐐀𐐀", "https://example.test/event?room=7",
		"www.example.test/?room=7 ㅋㅋ", "ＨＴＴＰＳ：／／example.test/?room=7", "링크 https://example.test/?room=7"
	})
	void dropsNoiseShortUnmatchedMessagesAndUrlQueryStrings(String text) {
		assertThat(classifier.classify(text)).isEqualTo(Decision.DROP);
	}
}
