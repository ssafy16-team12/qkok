package com.team12.platform;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;

class RuntimeProfileTest {
	@Test
	void apiAndChatStartWithWebServer() {
		for (String role : new String[] {"api", "chat"}) {
			try (var app = new SpringApplicationBuilder(PlatformApplication.class)
				.profiles(role, "local")
				.run("--server.port=0", "--spring.flyway.enabled=false")) {
				assertThat(app.getEnvironment().getActiveProfiles()).contains(role);
				assertThat(app.getEnvironment().getProperty("local.server.port")).isNotBlank();
			}
		}
	}

	@Test
	void workerStartsWithoutWebServer() {
		try (var app = new SpringApplicationBuilder(PlatformApplication.class)
			.profiles("persister", "classifier", "push", "local")
			.run("--spring.main.web-application-type=none")) {
			assertThat(app.getEnvironment().getActiveProfiles()).contains("persister", "classifier", "push");
			assertThat(app.getEnvironment().getProperty("local.server.port")).isNull();
		}
	}
}
