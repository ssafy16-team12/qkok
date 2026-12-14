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

	public Decision classify(String text) {
		String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC);
		String message = removeUrls(normalized).strip();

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

	private static String removeUrls(String text) {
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
