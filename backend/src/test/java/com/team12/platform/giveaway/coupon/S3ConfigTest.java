package com.team12.platform.giveaway.coupon;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class S3ConfigTest {
	private final ApplicationContextRunner runner = new ApplicationContextRunner()
		.withUserConfiguration(S3Config.class)
		.withPropertyValues(
			"qkok.coupon-storage.enabled=true",
			"qkok.coupon-storage.bucket=coupon-images",
			"qkok.coupon-storage.region=ap-northeast-2",
			"qkok.coupon-storage.endpoint=http://127.0.0.1:9000",
			"qkok.coupon-storage.access-key=local-user",
			"qkok.coupon-storage.secret-key=local-secret");

	@ParameterizedTest
	@ValueSource(strings = {"api", "persister"})
	void apiAndPersisterRolesRegisterStorage(String role) {
		runner.withInitializer(context -> context.getEnvironment().setActiveProfiles(role))
			.run(context -> assertThat(context).hasSingleBean(S3Service.class));
	}

	@ParameterizedTest
	@ValueSource(strings = {"chat", "classifier", "push"})
	void otherRolesDoNotRegisterStorage(String role) {
		runner.withInitializer(context -> context.getEnvironment().setActiveProfiles(role))
			.run(context -> assertThat(context).doesNotHaveBean(S3Service.class));
	}

	@Test
	void storageIsNotRegisteredUntilEnabled() {
		runner.withInitializer(context -> context.getEnvironment().setActiveProfiles("api"))
			.withPropertyValues("qkok.coupon-storage.enabled=false")
			.run(context -> assertThat(context).doesNotHaveBean(S3Service.class));
	}

	@Test
	void accessKeyWithoutSecretKeyFailsStartup() {
		runner.withInitializer(context -> context.getEnvironment().setActiveProfiles("api"))
			.withPropertyValues("qkok.coupon-storage.secret-key=")
			.run(context -> assertThat(context).hasFailed());
	}
}
