package com.team12.platform.question.classifier;

import java.text.Normalizer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class QuestionRuleClassifier {
	private static final Pattern URL = Pattern.compile("(?i)(?:https?://|www\\.)[^\\s\\p{Z}<>\"\\[\\]]+");
	private static final Pattern MEANINGFUL_CHARACTER = Pattern.compile(
		"[\\p{L}\\p{N}&&[^\\p{InHangul_Jamo}\\p{InHangul_Compatibility_Jamo}"
			+ "\\p{InHangul_Jamo_Extended_A}\\p{InHangul_Jamo_Extended_B}]]");
	// 대상과 묻는 내용이 모두 분명한 경우에만 모델 판별을 생략한다.
	private static final Pattern EVENT_TOPIC = Pattern.compile(
		"행사|세션|강연|발표|온라인|중계|티켓|촬영|사진|영상|간식|식사|휴식|알림|채택|시작|종료|마감|접수|입장|신청|등록|추첨|응모|당첨|경품|쿠폰|주차|"
			+ "자료|슬라이드|다시보기|녹화|다운로드|링크|일정|시간|시각|장소|위치|화장실|요금|비용|이유|원리|차이|기준|[0-9]+부");
	private static final Pattern FACT = Pattern.compile("언제(?!나)|어디|몇[시분명개번일]|얼마(?!나)|어떻게|무엇");
	private static final Pattern AVAILABILITY = Pattern.compile(
		"(?:가능한가요|가능합니까|수있나요|수있을까요|도되나요|도될까요|도됩니까|알림[이도]?오나요|(?:링크|비용|요금|주차비)[가도]?있나요)\\z");
	private static final Pattern INFORMATION_REQUEST = Pattern.compile(
		"(?:방법|절차|조건|자격)(?:(?:을|를|도)?(?:좀)?알려주세요|(?:이|가)?궁금(?:합니다|해요))\\z");
	private static final Pattern AUDIENCE = Pattern.compile(
		"다들|여러분|친구야|(?:^|\\s)(?:너|형|누나|오빠|언니)(?:\\s|[,!])|(?:^|\\s)@[\\p{L}\\p{N}]+");
	private static final Pattern AUDIENCE_SMALL_TALK = Pattern.compile(
		"(?:다들|여러분)[,!]?(?:(?:아침|점심|저녁|밥)(?:은|는)?(?:먹었나요|드셨나요)|(?:잘)?들리세요)"
			+ "|(?:친구야|너|형|누나|오빠|언니)[,!]?(?:어디쯤왔어|어디서만날까)");
	private static final Pattern DIRECT_QUESTION_ENDING = Pattern.compile(
		"(?:[하되있없받주보오끝나가치시리셨됐했]나요|까요|[인은는건한뭔떤]가요|습니까|입니까|합니까|됩니까|는지요|인지요)\\z");
	private static final Pattern FACT_ENDING = Pattern.compile(
		"(?:(?:어디|얼마|언제)(?:예요|에요|인가요|죠)|(?:어디서|언제|어떻게)(?:확인|조회|수령|신청)해요|몇명(?:을|이나)?뽑아요)\\z");
	private static final Pattern DIRECT_ENDING = Pattern.compile(
		"(?:요|죠|까|언제|어디|몇[시분명개번일]|얼마(?!나)|어떻게|무엇)\\z");
	private static final Pattern PEER_EXPERIENCE = Pattern.compile(
		"(?:너|친구야|형|누나|오빠|언니|[가-힣]{2,3}[아야])[,!]?[^.!?❓❔]*[했았었됐]어");
	private static final Pattern SHORT_INQUIRY = Pattern.compile(
		"(?:가능|불가|제공|허용|예정|필요|유료|무료|되나|돼|있음|없음|있어|없어)\\z");
	private static final Pattern TRAILING = Pattern.compile("[ᄏ후ᅲ\\p{P}\\p{S}\\p{M}\\s]+\\z");
	private static final Pattern QUESTION_MARK = Pattern.compile("[?❓❔]");
	private static final Pattern CONTEXT_FREE = Pattern.compile(
		"네|저요|응|왜|뭐|헐|진짜|뭐지|뭐야|이게뭐야|왜요|주세요|해줘|부탁해|할까요|이게맞아"
			+ "|(?:와)?신나요|기억이나요|언제|어디|어디서|어디에|어디에서|누구야|무엇을|얼마예요");
	private static final Pattern QUESTION_WORD = Pattern.compile(
		"(?<![\\p{L}\\p{N}])(?:언제(?:부터|까지|쯤|예요|야|요)?"
			+ "|어디(?:서|에(?:서|는|도)?|로|까지|부터|쯤|야|예요|요)?"
			+ "|누가(?:요)?|누구(?:를|랑|한테|에게|야|예요|요)?"
			+ "|무엇(?:을|이|이야|이에요|이죠|요)?|뭐(?:가|를|야|지|죠|요)?|왜(?:요)?|어떻게"
			+ "|얼마(?:나|에|씩|쯤|야|예요|요)?|몇(?:\\h*[시명개번](?:에(?:요)?|예요|부터|까지|쯤|야|요)?)?"
			+ "|어느|어떤|무슨)(?![\\p{L}\\p{N}])");
	// 희망을 나타내는 “좋겠습니다” 자체보다 상대에게 행동을 청하는 보조 용언을 본다.
	private static final Pattern REQUEST_PHRASE = Pattern.compile(
		"주(?:세요|실|시면|시기|시길|시겠|십시오|셨으면|셨음|길바|기를바)|해줘|알려줘|보여줘|부탁|요청|궁금|알고싶|받고싶"
			+ "|하는지|확인요|확인해|방법|조건|문의|가능한지");
	private static final Pattern ENGLISH_REQUEST = Pattern.compile(
		"(?i)^(?:(?:hi|hello|hey|excuse me|sorry|thanks?)[\\h,!:.]+)?"
			+ "(?:how|where|when|why|what|who|which|whose|can|could|may|might|would|should|shall|will|"
			+ "is|are|am|was|were|do|does|did|have|has|please)\\h+");
	private static final Pattern ENGLISH_PHRASE = Pattern.compile("(?i)[a-z]+[\\h,]+[a-z]+");

	private static final Pattern SPACING = Pattern.compile("[\\s\\p{Z}]+");
	// NFKC 변환 후의 ㅋ·ㅎ, 이모지와 문장 부호는 반응 끝에서만 무시한다.
	private static final String REACTION_SUFFIX = "[!~.。…ᄏᄒ\\p{So}\\p{Sk}\\p{M}\\u200D]*";
	private static final Pattern ENTRY = Pattern.compile(
		"(?:(?:제발)?(?:저요)+|(?:저도|저는|나도)?(?:케이크|커피|쿠폰|경품|선착순|랜덤)?"
			+ "(?:응모(?:요|합니다|할게요|해요|해봅니다)?|(?:참여|도전)(?:합니다|할게요|해요|해봅니다)|받고싶어요))"
			+ REACTION_SUFFIX);
	private static final Pattern REACTION = Pattern.compile(
		"(?:(?:오늘|다음)?(?:발표|강연|행사|세션)(?:가|이|도)?기대(?:돼요|됩니다)"
			+ "|(?:소리|목소리|음성)(?:가|이)?잘들(?:려요|립니다)|화면(?:이)?잘보(?:여요|입니다)"
			+ "|잘(?:보고|듣고)있(?:어요|습니다)|집중하고있어요|저왔어요|(?:와)?신기하다"
			+ "|오늘사람많네요|(?:다들)?(?:안녕하세요|반가워요|반갑습니다)|(?:오늘도)?감사합니다)"
			+ REACTION_SUFFIX);

	public Decision classify(String text) {
		String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC);
		String message = removeUrls(normalized).strip();

		String compact = SPACING.matcher(message).replaceAll("");
		String body = TRAILING.matcher(compact).replaceFirst("");
		if (isStandaloneNonQuestion(body)) {
			return Decision.DROP;
		}

		boolean marked = QUESTION_MARK.matcher(compact.substring(body.length())).find();
		if (!marked && REACTION.matcher(compact).matches()) {
			return Decision.DROP;
		}

		boolean topic = EVENT_TOPIC.matcher(body).find();
		boolean audience = AUDIENCE.matcher(message).find();
		boolean request = REQUEST_PHRASE.matcher(body).find();
		boolean directEnding = DIRECT_QUESTION_ENDING.matcher(body).find();
		boolean fact = FACT.matcher(body).find();
		boolean directFact = fact && (directEnding || FACT_ENDING.matcher(body).find()
			|| marked && DIRECT_ENDING.matcher(body).find());
		boolean specificRequest = AVAILABILITY.matcher(body).find() || INFORMATION_REQUEST.matcher(body).find();
		if (topic && (directFact || specificRequest) && !audience) {
			return Decision.QUESTION;
		}

		// “끝났나요”, “정해졌나요” 등 다양한 활용형은 자동 확정하지 않고 모델이 검토한다.
		boolean reviewEnding = directEnding || body.endsWith("나요");
		if (fact || reviewEnding || QUESTION_WORD.matcher(message).find() || request
			|| ENGLISH_REQUEST.matcher(message).find() || hasMarkedQuestion(message)) {
			return Decision.AMBIGUOUS;
		}
		return Decision.DROP;
	}

	private static boolean isStandaloneNonQuestion(String text) {
		// “다들”은 공통 장애를 설명할 때도 쓴다. 문장 전체가 청중 간 안부일 때만 제외한다.
		return !MEANINGFUL_CHARACTER.matcher(text).find() || ENTRY.matcher(text).matches()
			|| CONTEXT_FREE.matcher(text).matches() || AUDIENCE_SMALL_TALK.matcher(text).matches();
	}

	private static boolean hasMarkedQuestion(String message) {
		// 물음표가 문장 끝에 있든 인사말 앞에 있든 같은 기준으로 모델 검토 여부를 정한다.
		Matcher marks = QUESTION_MARK.matcher(message);
		int start = 0;
		while (marks.find()) {
			String original = message.substring(start, marks.start());
			String compact = SPACING.matcher(original).replaceAll("");
			String clause = TRAILING.matcher(compact).replaceFirst("");
			// 특정 참여자의 경험을 묻는 구어체는 행사 단어만으로 후보에 추가하지 않는다.
			boolean topicHint = EVENT_TOPIC.matcher(clause).find() && !PEER_EXPERIENCE.matcher(clause).matches();
			if (!isStandaloneNonQuestion(clause)
				&& (topicHint || DIRECT_ENDING.matcher(clause).find() || SHORT_INQUIRY.matcher(clause).find()
					|| ENGLISH_PHRASE.matcher(original).find())) {
				return true;
			}
			start = marks.end();
		}
		return false;
	}

	static String removeUrls(String text) {
		Matcher urls = URL.matcher(text);
		if (!urls.find()) {
			return text;
		}

		StringBuilder message = new StringBuilder(text.length());
		int nextStart = 0;
		do {
			message.append(text, nextStart, urls.start()).append(' ');
			nextStart = urlEnd(text, urls.start(), urls.end());
		} while (urls.find(nextStart));
		return message.append(text, nextStart, text.length()).toString();
	}

	private static int urlEnd(String text, int start, int end) {
		int beforeUrl = start - 1;
		while (beforeUrl >= 0 && Character.isWhitespace(text.charAt(beforeUrl))) {
			beforeUrl--;
		}
		if (beforeUrl < 0 || text.charAt(beforeUrl) != '(') {
			return end;
		}

		// URL 내부 괄호를 지나 링크를 감싼 괄호에서만 제거를 멈춥니다.
		int depth = 1;
		for (int index = start; index < end; index++) {
			char character = text.charAt(index);
			if (character == '(') {
				depth++;
			} else if (character == ')') {
				depth--;
				if (depth == 0) {
					return index;
				}
			}
		}
		return end;
	}

	public enum Decision {
		QUESTION,
		AMBIGUOUS,
		DROP
	}
}
