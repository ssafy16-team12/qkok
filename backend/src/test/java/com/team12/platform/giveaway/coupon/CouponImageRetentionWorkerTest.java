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
	void failedRunIsLeftForNextSchedule() {
		var retention = mock(CouponRetentionService.class);
		when(retention.purgeUnassigned()).thenThrow(new IllegalStateException("S3 unavailable"));
		var worker = new CouponImageRetentionWorker(retention);

		worker.purgeExpiredImages();

		verify(retention).purgeUnassigned();
	}

	@Test
	void runsBothRetentionRules() {
		var retention = mock(CouponRetentionService.class);
		var worker = new CouponImageRetentionWorker(retention);

		worker.purgeExpiredImages();

		verify(retention).purgeUnassigned();
		verify(retention).purgeAssigned();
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
	}
}
