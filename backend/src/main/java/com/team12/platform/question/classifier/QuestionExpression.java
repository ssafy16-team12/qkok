package com.team12.platform.question.classifier;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** 대표와 비교할 때만 쓰는 표현이다. 원문과 외부로 보내는 마스킹된 입력은 변경하지 않는다. */
record QuestionExpression(Intent intent, String subject, List<String> conditions, List<String> topics,
	boolean couponReceipt) {
	private static final QuestionTextMasker MASKER = new QuestionTextMasker();
	private static final Set<String> MODIFIERS = Set.of("오늘", "내일", "어제", "오전", "오후", "온라인", "오프라인", "현장",
		"어린이", "성인", "학생", "일반인", "무료", "유료", "초급", "중급", "고급", "영어", "한국어", "일본어", "중국어");
	private static final Pattern SPACES = Pattern.compile("[\\p{Z}\\s]+");
	private static final Pattern PUNCTUATION = Pattern.compile("\\p{P}+");
	private static final Pattern CONDITIONS = Pattern.compile(
		"[0-9]+(?:[.:/-][0-9]+)*(?:일차|회차|학년|세션|시|층|호|일|월|번)?|첫|마지막|오늘|어제|내일|이번|다음|이전|오전|오후|온라인|오프라인|현장|"
			+ "어린이|성인|학생|일반인|무료|유료|않|불가|안되|못하|없|취소|변경|환불|다시보기|실시간|"
			+ "아침|점심|저녁|좌석|출구|입구|출발|도착|진출|예선|본선|결승|영어|한국어|일본어|중국어|"
			+ "귀가|분실물|재배포|포스터|비밀번호|초급|중급|고급|남성|여성");
	// 보조 점수 하한을 더 낮출 때 필요한 명시적인 대상. 일반 명사나 문장 끝 어미는 포함하지 않는다.
	private static final Pattern TOPICS = Pattern.compile(
		"보관함|참가비|셔틀|간식|입장권|수료증|세션|통역|휴식|주차비|주차권|출석|현장접수|쿠폰|발표자료|와이파이|분실물|체험관");
	private static final Pattern FILLER = Pattern.compile(
		"알려주세요|알려주실|부탁드립니다|부탁해요|궁금합니다|궁금해요|안내|어디|언제|어떻게|"
			+ "몇시|몇분|얼마|시각|시간|장소|위치|방법|절차|요금|가격|비용|가능|인가요|하나요|되나요|있나요|주세요|"
			+ "시작|마감|종료|부터|까지|일정|길이|하는|하려면|되죠|[가-힣]나요$|해요$|어요$|아요$|합니다$");
	// ‘2부는 몇 시’도 ‘2세션’으로 비교한다. ‘2부스’와 ‘2부문’은 회차로 해석하지 않는다.
	private static final Pattern SESSION = Pattern.compile(
		"([0-9]+)(?:번째)?(?:세션|부(?=(?:는|가|의|도|만|에서?)?(?:언제|시작|종료|몇시)|$))");
	private static final Pattern ENTRY = Pattern.compile("진입로?|들어가(?:는|나요|죠|요|면|려)|들어갈");
	private static final Pattern EXIT = Pattern.compile("나가(?:는|나요|죠|요|면|려)|나갈");
	private static final Pattern STORAGE = Pattern.compile("(?:가방|짐|물품)(?:을|를)?(어디(?:에|서)?)?(?:맡기|맡길|맡겨|보관)");
	private static final Pattern SEPARATE_NUMBER = Pattern.compile("(?<=[0-9])[\\p{Z}\\s]+(?=[0-9])");
	private static final Pattern RECEIVE = Pattern.compile("수령|받[아는나으을죠]|받아요");

	static QuestionExpression of(String text) {
		String normalized = MASKER.comparisonText(text).toLowerCase(Locale.ROOT);
		String compact = SPACES.matcher(SEPARATE_NUMBER.matcher(normalized).replaceAll(",")).replaceAll("");
		String canonical = normalize(compact);
		String plain = PUNCTUATION.matcher(canonical).replaceAll("");
		var conditions = conditionsOf(canonical);
		var topics = TOPICS.matcher(plain).results().map(match -> match.group()).distinct().toList();
		return new QuestionExpression(Intent.detect(plain), FILLER.matcher(plain).replaceAll(""), conditions, topics,
			topics.equals(List.of("쿠폰")) && RECEIVE.matcher(plain).find());
	}

	private static List<String> conditionsOf(String text) {
		var tokens = CONDITIONS.matcher(text).results().map(match -> match.group()).toList();
		// 복수의 숫자·방향·행위는 어순에 따라 대상이 바뀔 수 있다. 한 대상의 수식어만 정렬한다.
		if (tokens.stream().filter(token -> !MODIFIERS.contains(token)).count() > 1
			|| tokens.stream().anyMatch(token -> !MODIFIERS.contains(token) && !Character.isDigit(token.charAt(0)))) {
			return tokens;
		}
		return tokens.stream().distinct().sorted().toList();
	}

	private static String normalize(String text) {
		String ordinals = text.replace("첫번째", "1번째").replace("두번째", "2번째")
			.replace("세번째", "3번째").replace("첫세션", "1세션");
		String sessions = SESSION.matcher(ordinals).replaceAll("$1세션");
		String aliases = sessions.replace("참여비용", "참가비").replace("참가비용", "참가비")
			.replace("참여비", "참가비").replace("주차요금", "주차비").replace("주차비용", "주차비")
			.replace("현장등록", "현장접수").replace("현장신청", "현장접수")
			.replace("쉬는시간", "휴식").replace("셔틀버스", "셔틀")
			.replace("집에갈", "귀가").replace("돌아가는", "귀가")
			.replace("외부공유", "재배포").replace("다른사람한테보내", "재배포")
			.replace("휠체어석", "휠체어좌석")
			.replace("분실물센터", "분실물").replace("잃어버린물건", "분실물")
			.replace("이수증명서", "수료증")
			.replace("물품보관소", "보관함").replace("물품보관함", "보관함");
		if (aliases.contains("어디") || aliases.contains("주차장") || aliases.contains("입구") || aliases.contains("출구")) {
			aliases = ENTRY.matcher(aliases).replaceAll("입구");
			aliases = EXIT.matcher(aliases).replaceAll("출구");
		}
		return STORAGE.matcher(aliases).replaceAll("보관함$1");
	}

	boolean conflicts(QuestionExpression other) {
		return !conditions.equals(other.conditions) || conflictsOnTopicOrIntent(other);
	}

	boolean differentTopic(QuestionExpression other) {
		return !topics.isEmpty() && !other.topics.isEmpty() && !topics.equals(other.topics);
	}

	boolean conflictsOnTopicOrIntent(QuestionExpression other) {
		if (differentTopic(other)) {
			return true;
		}
		if (intent == null || other.intent == null || intent == other.intent) {
			return false;
		}
		// 당첨 쿠폰은 동일한 수령 안내로 해결할 수 있다. 물리적인 배부 장소와 발급 절차에는 적용하지 않는다.
		boolean locationAndMethod = (intent == Intent.LOCATION && other.intent == Intent.METHOD)
			|| (intent == Intent.METHOD && other.intent == Intent.LOCATION);
		return !(locationAndMethod && couponReceipt && other.couponReceipt);
	}

	boolean sameTopicAndIntent(QuestionExpression other) {
		return intent != null && intent == other.intent && topics.size() == 1 && topics.equals(other.topics)
			&& (!topics.contains("세션") || !conditions.isEmpty());
	}

	boolean supports(QuestionExpression other) {
		if (intent == null || intent != other.intent) {
			return false;
		}
		for (int i = 0; i + 2 <= subject.length(); i++) {
			if (other.subject.contains(subject.substring(i, i + 2))) {
				return true;
			}
		}
		return false;
	}

	enum Intent {
		CONTACT("전화|연락처|연락할"),
		ELIGIBILITY("자격|대상|누구|누가|조건"),
		END("마감|종료|끝나|끝나는|언제까지|몇시까지|퇴실|체크아웃|닫는|닫아"),
		START("시작|언제부터|몇시부터|입실|체크인|여는|열리"),
		DURATION("몇분|얼마나걸|얼마나길|소요|시간길이"),
		TIME("몇시|언제|시각|시간|일정"),
		PAYMENT("결제|지불|납부방법"),
		LINK("다운로드|다운받|내려받|링크|파일|웹사이트|홈페이지|찍은사진"),
		LOCATION("어디|위치|장소|어느쪽|주소|타는곳"),
		COST("비용|가격|요금|얼마|금액|참가비|주차비"),
		METHOD("어떻게|방법|절차|수단");

		private final Pattern pattern;

		Intent(String pattern) {
			this.pattern = Pattern.compile(pattern);
		}

		static Intent detect(String text) {
			for (var intent : values()) {
				if (intent.pattern.matcher(text).find()) {
					return intent;
				}
			}
			return null;
		}
	}
}
