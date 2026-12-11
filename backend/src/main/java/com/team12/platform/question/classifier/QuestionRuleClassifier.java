package com.team12.platform.question.classifier;

import java.text.Normalizer;
import java.util.regex.Pattern;

public final class QuestionRuleClassifier {
	private static final int MIN_AMBIGUOUS_LENGTH = 5;
	private static final Pattern URL = Pattern.compile("(?i)(?:https?://|www\\.)[^\\s\\p{Z}<>\"\\[\\]()]+");
	private static final Pattern MEANINGFUL_CHARACTER = Pattern.compile(
		"[\\p{L}\\p{N}&&[^\\p{InHangul_Jamo}\\p{InHangul_Compatibility_Jamo}"
			+ "\\p{InHangul_Jamo_Extended_A}\\p{InHangul_Jamo_Extended_B}]]");
	private static final Pattern QUESTION_ENDING = Pattern.compile(
		"(?:나요|까요|인가요|은가요|는가요|건가요|습니까|입니까|합니까|됩니까|는지요|인지요)[\\p{P}\\p{S}\\p{M}\\s]*\\z");
	private static final Pattern QUESTION_WORD = Pattern.compile(
		"(?<![\\p{L}\\p{N}])(?:언제|어디(?:서|로)?|누가|누구|무엇|뭐(?:가|를|야|지|죠|요)?|왜(?:요)?"
			+ "|어떻게|얼마|몇(?:\\s*[시명개])?|어느|어떤|무슨)(?![\\p{L}\\p{N}])");
	private static final Pattern REQUEST_PHRASE = Pattern.compile("주세요|해줘|알려줘|보여줘|부탁");

	public Decision classify(String text) {
		String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC);
		String message = URL.matcher(normalized).replaceAll(" ").strip();

		// 물음표가 있어도 본문이 기호나 자모뿐인 채팅은 제외합니다.
		if (!MEANINGFUL_CHARACTER.matcher(message).find()) {
			return Decision.DROP;
		}
		if (message.contains("?") || QUESTION_ENDING.matcher(message).find()) {
			return Decision.QUESTION;
		}
		if (message.codePointCount(0, message.length()) >= MIN_AMBIGUOUS_LENGTH
			|| QUESTION_WORD.matcher(message).find() || REQUEST_PHRASE.matcher(message).find()) {
			return Decision.AMBIGUOUS;
		}
		return Decision.DROP;
	}

	public enum Decision {
		QUESTION,
		AMBIGUOUS,
		DROP
	}
}
