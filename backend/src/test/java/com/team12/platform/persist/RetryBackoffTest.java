package com.team12.platform.persist;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.Test;

class RetryBackoffTest {
	@Test
	void doublesFromOneHundredMillisecondsUpToFiveSecondsAndResets() {
		var backoff = new RetryBackoff(Duration.ofMillis(100), Duration.ofSeconds(5));

		assertThat(backoff.next()).isEqualTo(Duration.ofMillis(100));
		assertThat(backoff.next()).isEqualTo(Duration.ofMillis(200));
		assertThat(backoff.next()).isEqualTo(Duration.ofMillis(400));
		assertThat(backoff.next()).isEqualTo(Duration.ofMillis(800));
		assertThat(backoff.next()).isEqualTo(Duration.ofMillis(1600));
		assertThat(backoff.next()).isEqualTo(Duration.ofMillis(3200));
		assertThat(backoff.next()).isEqualTo(Duration.ofSeconds(5));
		assertThat(backoff.next()).isEqualTo(Duration.ofSeconds(5));

		backoff.reset();
		assertThat(backoff.next()).isEqualTo(Duration.ofMillis(100));
	}
}
