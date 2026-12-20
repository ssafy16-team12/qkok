package com.team12.platform.question.classifier;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.stream.Collectors;

import com.team12.platform.question.classifier.QuestionGroupMatcher.Match;

// 평가 시 고정한 QA-122 판정기를 복제하지 않고 직접 실행한다.
final class Matcher {
	public static void main(String[] args) throws Exception {
		var reader = new BufferedReader(new InputStreamReader(System.in));
		var masker = new QuestionTextMasker();
		for (String line; (line = reader.readLine()) != null;) {
			var fields = line.split("\t");
			if (fields.length == 1) {
				System.out.println(masker.mask(line));
				continue;
			}
			if (fields[0].equals("@guard") && fields[1].equals("v1")) {
				var guards = Arrays.stream(fields).skip(2).map(Rejection::of).toList();
				System.out.println(guards.stream().map(guard -> guards.stream()
					.map(other -> guard.blocks(other) ? "1" : "0").collect(Collectors.joining()))
					.collect(Collectors.joining(",")));
				continue;
			}
			var candidates = new ArrayList<Match>();
			for (int i = 1; i < fields.length; i += 4) {
				candidates.add(new Match(Long.parseLong(fields[i]), Double.parseDouble(fields[i + 1]),
					Double.parseDouble(fields[i + 2]), fields[i + 3]));
			}
			var match = QuestionGroupMatcher.choose(fields[0], candidates);
			System.out.println(match == null ? -1 : match.id());
		}
	}
}
