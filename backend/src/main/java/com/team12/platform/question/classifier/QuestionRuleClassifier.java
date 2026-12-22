package com.team12.platform.question.classifier;

import java.text.Normalizer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class QuestionRuleClassifier {
	private static final int MIN_AMBIGUOUS_LENGTH = 5;
	private static final Pattern URL = Pattern.compile("(?i)(?:https?://|www\\.)[^\\s\\p{Z}<>\"\\[\\]]+");
	private static final Pattern MEANINGFUL_CHARACTER = Pattern.compile(
		"[\\p{L}\\p{N}&&[^\\p{InHangul_Jamo}\\p{InHangul_Compatibility_Jamo}"
			+ "\\p{InHangul_Jamo_Extended_A}\\p{InHangul_Jamo_Extended_B}]]");
	private static final Pattern QUESTION_ENDING = Pattern.compile(
		"(?:나요|까요|인가요|은가요|는가요|건가요|습니까|입니까|합니까|됩니까|는지요|인지요)[\\p{P}\\p{S}\\p{M}\\s]*\\z");
	private static final Pattern QUESTION_WORD = Pattern.compile(
		"(?<![\\p{L}\\p{N}])(?:언제(?:부터|까지|쯤|예요|야|요)?"
			+ "|어디(?:서|에(?:서|는|도)?|로|까지|부터|쯤|야|예요|요)?"
			+ "|누가(?:요)?|누구(?:를|랑|한테|에게|야|예요|요)?"
			+ "|무엇(?:을|이|이야|이에요|이죠|요)?|뭐(?:가|를|야|지|죠|요)?|왜(?:요)?|어떻게"
			+ "|얼마(?:나|에|씩|쯤|야|예요|요)?|몇(?:\\h*[시명개번](?:에(?:요)?|예요|부터|까지|쯤|야|요)?)?"
			+ "|어느|어떤|무슨)(?![\\p{L}\\p{N}])");
	private static final Pattern REQUEST_PHRASE = Pattern.compile("주세요|해줘|알려줘|보여줘|부탁");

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

		// 물음표가 있어도 본문이 기호나 자모뿐인 채팅은 제외합니다.
		if (!MEANINGFUL_CHARACTER.matcher(message).find()) {
			return Decision.DROP;
		}
		if (message.contains("?") || message.contains("❓") || message.contains("❔")
			|| QUESTION_ENDING.matcher(message).find()) {
			return Decision.QUESTION;
		}
		// 단어가 겹치는 문의나 자료 요청까지 버리지 않도록 문장 전체만 비교한다.
		String compact = SPACING.matcher(message).replaceAll("");
		if (ENTRY.matcher(compact).matches() || REACTION.matcher(compact).matches()) {
			return Decision.DROP;
		}
		if (message.codePointCount(0, message.length()) >= MIN_AMBIGUOUS_LENGTH
			|| QUESTION_WORD.matcher(message).find() || REQUEST_PHRASE.matcher(message).find()) {
			return Decision.AMBIGUOUS;
		}
		return Decision.DROP;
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
