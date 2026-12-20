package com.team12.platform.question.classifier;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

// QA-125 실험에서만 사용한다. 원문, 임베딩, 기존 Java 판정에는 영향을 주지 않는다.
record Rejection(QuestionExpression expression, Set<Pattern> topics, String compact) {
	// 서로 다른 대상을 명시한 경우에만 차단한다. 단어가 없다는 이유로 대상을 추측하지 않는다.
	private static final Pattern[] TOPICS = patterns(
		"교재", "안내책자|안내서|팸플릿", "휴식|쉬는시간|쉬어|쉬는지", "간식|다과", "출석", "현장등록|현장접수|현장신청",
		"숙소|체크인|체크아웃|입실|퇴실|방에들어|방을비", "셔틀|버스", "체험수업|체험강좌", "공연장|공연관람",
		"쿠폰|상품권", "당첨자명단|추첨결과|당첨여부|당첨자발표", "단체사진|찍은사진", "발표자료|슬라이드",
		"생방송|다시보기|중계|방송|녹화본", "확인메일", "주차비|주차요금", "도시락", "노트북");
	// 한 축의 반대 조건끼리만 비교한다. 예를 들어 ‘받는 곳’과 ‘파일’은 동시에 성립할 수 있다.
	private static final Pattern[][] OPPOSITES = {
		patterns("귀가|집에갈|돌아가", "행사장행|행사장까지|행사장가는"),
		patterns("실시간중계|생방송|온라인으로지금", "다시보기|녹화본|끝난방송"),
		patterns("종이|인쇄본|배부장소", "pdf|다운로드|내려받"),
		patterns("몇명|정원|인원수", "몇분|소요시간|얼마나걸"),
		patterns("체크인|입실|방에들어", "체크아웃|퇴실|방을비"),
		patterns("유효기간|사용기한|언제까지쓸", "수령|어디서받|어떻게받"),
		patterns("대여|빌리", "반납|돌려드")
	};

	private static Pattern[] patterns(String... values) {
		return Stream.of(values).map(Pattern::compile).toArray(Pattern[]::new);
	}

	private static Set<Pattern> tags(Pattern[] patterns, String text) {
		return Stream.of(patterns).filter(p -> p.matcher(text).find()).collect(Collectors.toSet());
	}

	static Rejection of(String text) {
		String compact = Normalizer.normalize(text, Normalizer.Form.NFKC)
			.toLowerCase(Locale.ROOT).replaceAll("[\\p{Z}\\s]+", "");
		// ‘실시간’의 ‘시간’을 시각 질문으로 읽지 않게 한다.
		// ‘대여는’의 조사 때문에 ‘여는’이 시작 시각으로 분류되는 경우를 제외한다.
		String normalized = compact.replace("대여는", "대여")
			.replace("빈자리", "좌석").replace("자유석", "자유좌석")
			.replace("진입", "입구").replace("pdf", "파일").replace("떠나", "출발")
			.replace("실시간중계", "생방송").replace("온라인으로지금", "생방송")
			.replace("끝난방송", "다시보기").replace("녹화본", "다시보기");
		if (normalized.matches(".*(생방송|다시보기).*") && normalized.contains("어디서볼")) {
			normalized = normalized.replace("어디서볼", "링크");
		}
		return new Rejection(QuestionExpression.of(normalized), tags(TOPICS, compact), compact);
	}

	boolean blocks(Rejection other) {
		return expression.conflicts(other.expression)
			|| different(topics, other.topics)
			|| Stream.of(OPPOSITES).anyMatch(pair -> opposite(pair, other) || other.opposite(pair, this));
	}

	private boolean opposite(Pattern[] pair, Rejection other) {
		return pair[0].matcher(compact).find() && pair[1].matcher(other.compact).find();
	}

	private static boolean different(Set<Pattern> a, Set<Pattern> b) {
		return !a.isEmpty() && !b.isEmpty() && !a.equals(b);
	}
}
