package com.team12.platform.persist;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;

import io.micrometer.core.instrument.MeterRegistry;

class ChatStreamCleanupWorkerSettingsTest {
	@Test
	void rejectsAnEndedKeyTtlShorterThanTheChatNodeLiveCache() {
		assertThatThrownBy(() -> worker(Duration.ofSeconds(60), Duration.ofMillis(500), Duration.ofMinutes(10)))
			.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("ended-key-ttl");
		assertThatThrownBy(() -> worker(Duration.ofSeconds(60), Duration.ofMinutes(9), Duration.ofMinutes(10)))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatCode(() -> worker(Duration.ofSeconds(60), ChatStreamCleanupWorker.MIN_ENDED_KEY_TTL,
			Duration.ofMinutes(10))).doesNotThrowAnyException();
	}

	@Test
	void rejectsNonPositiveRetentionAndAlertTimes() {
		assertThatThrownBy(() -> worker(Duration.ZERO, Duration.ofDays(7), Duration.ofMinutes(10)))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> worker(Duration.ofSeconds(60), Duration.ofDays(7), Duration.ZERO))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@SuppressWarnings("unchecked")
	private static ChatStreamCleanupWorker worker(Duration retention, Duration endedKeyTtl, Duration alertAfter) {
		ObjectProvider<MeterRegistry> meters = mock(ObjectProvider.class);
		when(meters.getIfAvailable(any())).thenAnswer(call -> ((Supplier<MeterRegistry>)call.getArgument(0)).get());
		return new ChatStreamCleanupWorker(mock(StringRedisTemplate.class), mock(ChatStreamCleanupRepository.class),
			retention, endedKeyTtl, alertAfter, meters);
	}
}
