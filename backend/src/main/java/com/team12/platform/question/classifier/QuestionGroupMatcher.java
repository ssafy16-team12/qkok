package com.team12.platform.question.classifier;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** 유사도 순 상위 세 묶음에서 답변 조건과 대표 질문까지 확인한다. */
final class QuestionGroupMatcher {
	private static final Pattern SPACE = Pattern.compile("[\\p{Z}\\s\\p{P}]+");
	private static final Pattern QUALIFIER = Pattern.compile(
		"[0-9]+(?:[.:/-][0-9]+)*|첫(?:번째)?|두번째|세번째|오늘|어제|내일|이번|다음|이전|오전|오후|온라인|오프라인|현장|"
			+ "어린이|성인|학생|일반인|무료|유료|않|불가|안되|못하|없|취소|변경|환불|다시보기|실시간|"
			+ "아침|점심|저녁|좌석|출구|입구|출발|도착|진출|예선|본선|결승|영어|한국어|일본어|중국어");
	private static final Pattern FILLER = Pattern.compile(
		"알려주세요|알려주실|부탁드립니다|부탁해요|궁금합니다|궁금해요|안내|어디|언제|어떻게|"
			+ "몇시|몇분|얼마|시각|시간|장소|위치|방법|절차|요금|가격|비용|가능|인가요|하나요|되나요|있나요|주세요|"
			+ "시작|마감|종료|부터|까지|일정|길이|하는|하려면|되죠|[가-힣]나요$|해요$|합니다$");

	private QuestionGroupMatcher() {
		// 정렬된 후보에 대한 판정만 담당한다.
	}

	static Match choose(String question, List<Match> matches) {
		var request = Request.of(question);
		Match best = null;
		for (int index = 0; index < matches.size(); index++) {
			var candidate = matches.get(index);
			// 네 번째는 마지막 후보와의 격차 확인용이다. 더 깊은 순위로 내려가지 않는다.
			if (index == 3) {
				return separated(best, candidate);
			}
			if (candidate.representativeScore() == null || candidate.text() == null) {
				return null;
			}
			var reference = Request.of(candidate.text());
			if (request.conflicts(reference)) {
				continue;
			}
			if (best != null) {
				return separated(best, candidate);
			}
			boolean strong = candidate.score() >= 0.80 && candidate.representativeScore() >= 0.70;
			boolean supported = candidate.score() >= 0.60 && candidate.representativeScore() >= 0.55
				&& request.supports(reference);
			if (!strong && !supported) {
				return null;
			}
			best = candidate;
		}
		return best;
	}

	private static Match separated(Match best, Match runnerUp) {
		return best != null && best.score() - runnerUp.score() >= 0.03 ? best : null;
	}

	record Match(long id, double score, Double representativeScore, String text) {
	}

	private record Request(Intent intent, String subject, List<String> qualifiers) {
		static Request of(String text) {
			String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
			String plain = SPACE.matcher(normalized).replaceAll("");
			return new Request(Intent.detect(plain), FILLER.matcher(plain).replaceAll(""),
				QUALIFIER.matcher(normalized.replace(" ", "")).results().map(match -> match.group()).toList());
		}

		boolean conflicts(Request other) {
			return !qualifiers.equals(other.qualifiers)
				|| (intent != null && other.intent != null && intent != other.intent);
		}

		boolean supports(Request other) {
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
	}

	private enum Intent {
		END("마감|종료|끝나|끝나는|언제까지|몇시까지|퇴실|체크아웃"),
		START("시작|언제부터|몇시부터|입실|체크인"),
		DURATION("몇분|얼마나|소요|시간길이"),
		TIME("몇시|언제|시각|시간|일정"),
		LINK("다운로드|내려받|링크|파일|웹사이트|홈페이지"),
		LOCATION("어디|위치|장소|어느쪽|주소"),
		COST("비용|가격|요금|얼마|금액"),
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
