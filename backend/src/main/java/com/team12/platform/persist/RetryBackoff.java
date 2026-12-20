package com.team12.platform.persist;

import java.time.Duration;

/**
 * 일시 오류 재시도 간격. 처음 값에서 두 배씩 늘려 최대 값에서 멈추고, 성공하면 처음 값으로 돌아간다(SPEC 16.2: 100ms~5초).
 */
final class RetryBackoff {
	private final Duration initial;
	private final Duration max;
	private Duration next;

	RetryBackoff(Duration initial, Duration max) {
		this.initial = initial;
		this.max = max;
		this.next = initial;
	}

	Duration next() {
		Duration current = next;
		Duration doubled = next.multipliedBy(2);
		next = doubled.compareTo(max) > 0 ? max : doubled;
		return current;
	}

	void reset() {
		next = initial;
	}
}
