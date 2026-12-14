package com.team12.platform.question.classifier;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.team12.platform.question.classifier.QuestionRuleClassifier.Decision;

class QuestionRuleClassifierTest {
	private final QuestionRuleClassifier classifier = new QuestionRuleClassifier();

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
