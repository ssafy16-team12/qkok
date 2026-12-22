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
	@ValueSource(strings = {
		"저도 응모할 수 있나요", "응모는 언제까지인가요?", "발표 자료는 어디서 내려받나요？",
		"2부는 몇 시에 시작해요❓", "주차 가능한가요", "다시보기 링크가 있나요❔", "쿠폰은 어디서 받나요",
		"언제 시작하나요 https://example.test/guide", "응모합니다! 접수 마감이 몇 시인가요?",
		"Redis를 선택하신 이유는 무엇인가요?", "주차비 얼마예요", "화장실 어디예요",
		"응모 방법 알려주세요", "등록 조건이 궁금합니다", "당첨 결과는 어디서 확인해요", "답변이 끝나면 알림이 오나요",
		"내 질문이 채택됐는지 확인할 수 있나요?", "추첨은 몇 명 뽑아요",
		"같이 찍은 사진은 어디서 볼 수 있나요?", "촬영한 영상 올려도 될까요?",
		"발표 자료 재배포해도 되나요?", "간식은 어디서 나눠 주나요?"
	})
	void confirmsOnlySpecificEventInquiries(String text) {
		assertThat(classifier.classify(text)).isEqualTo(Decision.QUESTION);
	}

	@ParameterizedTest
	@ValueSource(strings = {
		"발표 자료 받고 싶어요", "소리 잘 들려요, 화면도 공유해 주세요",
		"저도 응모요. 추첨 시간이 궁금해요", "소리가 작아요 좀 키워 주세요", "케이크 응모 조건",
		"오늘 발표 기대돼요. 자료도 부탁드려요", "질문도 받고 싶어요", "저도 링크 받고 싶어요"
	})
	void sendsRequestsAndMixedMessagesForReview(String text) {
		assertThat(classifier.classify(text)).isEqualTo(Decision.AMBIGUOUS);
	}

	@ParameterizedTest
	@ValueSource(strings = {
		"너 접수했어?", "민수야 쿠폰 받았어?", "친구야, 어디쯤 왔어?", "여러분 들리세요?", "다들 점심 드셨나요?",
		"저요? ㅋㅋㅋ", "여러분 들리세요? ㅎㅎ", "네? 감사합니다", "왜?", "네？", "3?", "할까요🙂", "Hello everyone!", "Thanks for the talk!",
		"와 신나요", "기억이 나요", "뭐지?", "이게 맞아?",
		"저도 응모요❔", "받고 싶어요?", "저요?", "응모합니다?", "응모합니다 ㅋㅋ?", "가나다라마", "어디에", "어디에서", "누구야", "얼마예요", "무엇을",
		"저도 당첨되면 좋겠어요", "오늘 날씨가 좋으면 좋겠습니다", "오늘 강연 정말 기대됩니다!", "진짜 좋은 발표였어요", "행사 일정 확인", "발표는 두 시라고 들었어요",
		"뭐", "왜요", "주세요", "해줘", "부탁해", "𐐀𐐀𐐀𐐀𐐀",
		"ㅁㄴㅇ치ㅏㅢㅏ므치ㅏ므치마느ㅏ밍ㅁㄴ?", "춰ㅏ추마춰마누처ㅏ문차으밍?"
	})
	void dropsNoiseEntriesAndStatementsRegardlessOfLengthOrPunctuation(String text) {
		assertThat(classifier.classify(text)).isEqualTo(Decision.DROP);
	}

	@ParameterizedTest
	@ValueSource(strings = {
		"아이랑 같이 들어가도 될까요?", "다 같이 사진 찍으려면 어디로 가죠",
		"지금 시작? 알려주세요", "시작하나요", "큐콕인가요!", "입장됩니까", "소리 잘 들려요？", "화면 잘 보여요❓",
		"여러분 경품 응모 방법 알려주세요", "다들 발표 자료 어디서 받나요?", "너 행사 몇 시에 시작하는지 알아?",
		"장애가 나면 어떻게 복구하죠", "왜 큐를 쓰셨나요?", "자료도 주시나요",
		"Can I get the slides?", "링크확인요 https://example.test/event?room=7", "발표자료는요?"
	})
	void reviewsPossibleQuestionsInsteadOfAcceptingPunctuationOrEndingsAlone(String text) {
		assertThat(classifier.classify(text)).isEqualTo(Decision.AMBIGUOUS);
	}

	@ParameterizedTest
	@ValueSource(strings = {
		"행사 끝났나요", "당첨자가 정해졌나요", "지금 입장해도 괜찮나요", "신청은 언제 닫혔나요",
		"다들 화면이 안 보이는데 화면 공유 켜져 있나요?", "다들 접속이 끊기는데 복구됐나요",
		"여러분 들리세요? 마이크 켜져 있나요", "다들 점심 드셨나요? 질문은 어디에 쓰나요"
	})
	void routesOtherConjugationsAndSharedProblemsToTheModel(String text) {
		assertThat(classifier.classify(text)).isEqualTo(Decision.AMBIGUOUS);
	}

	@ParameterizedTest
	@ValueSource(strings = {
		"민수야 쿠폰 받았어? 주차 가능?", "마이크 켜져 있나요 ㅠㅠ", "마이크 켜져 있어요? 감사합니다", "마이크 켜져 있나요? ㅠㅠ", "마이크 켜져 있어요？ 감사합니다",
		"네? 마이크 켜져 있나요❓ ㅠㅠ", "마이크 작동하죠?! 고맙습니다", "녹화 영상? 감사합니다"
	})
	void reviewsQuestionsFollowedByOtherText(String text) {
		assertThat(classifier.classify(text)).isEqualTo(Decision.AMBIGUOUS);
	}

	@ParameterizedTest
	@ValueSource(strings = {"주차 가능", "발표 자료 공유 가능", "사진 촬영 가능", "마이크 사용 가능", "다시보기 제공", "쿠폰은"})
	void reviewsAbbreviatedQuestionsWithOrWithoutClosingText(String text) {
		assertThat(classifier.classify(text + "?")).isEqualTo(Decision.AMBIGUOUS);
		assertThat(classifier.classify(text + "? 감사합니다")).isEqualTo(Decision.AMBIGUOUS);
	}

	@ParameterizedTest
	@ValueSource(strings = {
		"화면을 크게 해주시면 좋겠습니다", "음량 좀 올려주시면 감사하겠습니다", "발표 자료 공유해 주시기 바랍니다",
		"슬라이드로 돌아가 주십시오", "화면을 확대해 주셨으면 합니다", "자막을 켜 주시겠어요", "다시보기 링크 요청합니다"
	})
	void reviewsPoliteRequestsForHostActions(String text) {
		assertThat(classifier.classify(text)).isEqualTo(Decision.AMBIGUOUS);
	}

	@ParameterizedTest
	@ValueSource(strings = {
		"Would you share the slides?", "May I ask for the recording link?", "Hello, can I get the slides?",
		"Hello, can I get the slides", "Excuse me, would you repeat that", "Slides available? Thanks!",
		"Hi everyone, any captions for this talk?"
	})
	void reviewsEnglishQuestionsWithoutDependingOnTheFirstWord(String text) {
		assertThat(classifier.classify(text)).isEqualTo(Decision.AMBIGUOUS);
	}

	@ParameterizedTest
	@ValueSource(strings = {"몇시에", "몇 시에", "2부 몇 시", "접수 언제까지"})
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
		"(https://example.test/a(b(c))?q=1)자료 언제",
		"( https://example.test/search?q=(test))자료 어디서"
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
