package com.team12.platform.persist;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * Redis Stream ID({@code 밀리초-순번}) 비교. 문자열 비교는 자릿수가 다르면 틀리므로 두 부분을 숫자로 비교한다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class StreamIds {
	static boolean isAfter(String id, String other) {
		return compare(id, other) > 0;
	}

	static int compare(String left, String right) {
		long[] leftParts = parse(left);
		long[] rightParts = parse(right);
		int time = Long.compareUnsigned(leftParts[0], rightParts[0]);
		return time != 0 ? time : Long.compareUnsigned(leftParts[1], rightParts[1]);
	}

	private static long[] parse(String id) {
		int dash = id.indexOf('-');
		if (dash < 0) {
			return new long[] {Long.parseUnsignedLong(id), 0};
		}
		return new long[] {Long.parseUnsignedLong(id.substring(0, dash)),
			Long.parseUnsignedLong(id.substring(dash + 1))};
	}
}
