package com.team12.platform.giveaway.coupon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.team12.platform.giveaway.service.CouponImageDeletionService;
import com.team12.platform.giveaway.service.CouponRetentionService;

class CouponImageRetentionWorkerTest {
	private final ApplicationContextRunner runner = new ApplicationContextRunner()
		.withUserConfiguration(MockRetention.class, CouponImageRetentionWorker.class)
		.withPropertyValues("qkok.coupon-storage.enabled=true");

	@Test
	void persisterWithCouponStorageSchedulesCleanup() {
		runner.withInitializer(context -> context.getEnvironment().setActiveProfiles("persister"))
			.run(context -> assertThat(context).hasSingleBean(CouponImageRetentionWorker.class));
	}

	@ParameterizedTest
	@ValueSource(strings = {"api", "chat", "classifier", "push"})
	void otherRolesDoNotScheduleCleanup(String role) {
		runner.withInitializer(context -> context.getEnvironment().setActiveProfiles(role))
			.run(context -> assertThat(context).doesNotHaveBean(CouponImageRetentionWorker.class));
	}

	@Test
	void cleanupIsNotScheduledWithoutCouponStorage() {
		runner.withInitializer(context -> context.getEnvironment().setActiveProfiles("persister"))
			.withPropertyValues("qkok.coupon-storage.enabled=false")
			.run(context -> assertThat(context).doesNotHaveBean(CouponImageRetentionWorker.class));
	}

	@Test
	void failingStepDoesNotStopTheOtherSteps() {
		var retention = mock(CouponRetentionService.class);
		var deletions = mock(CouponImageDeletionService.class);
		when(retention.purgeUnassigned()).thenThrow(new IllegalStateException("DB unavailable"));
		when(retention.purgeAssigned()).thenThrow(new IllegalStateException("DB unavailable"));
		var worker = new CouponImageRetentionWorker(retention, deletions);

		worker.purgeExpiredImages();

		verify(retention).purgeUnassigned();
		verify(retention).purgeAssigned();
		verify(deletions).processDue(CouponImageRetentionWorker.DELETIONS_PER_RUN);
	}

	/**
	 * 서비스 클래스의 Profile 조건과 무관하게 Worker의 등록 조건만 확인하도록 목을 제공한다.
	 */
	@Configuration(proxyBeanMethods = false)
	static class MockRetention {
		@Bean
		CouponRetentionService couponRetentionService() {
			return mock(CouponRetentionService.class);
		}

		@Bean
		CouponImageDeletionService couponImageDeletionService() {
			return mock(CouponImageDeletionService.class);
		}
	}
}
