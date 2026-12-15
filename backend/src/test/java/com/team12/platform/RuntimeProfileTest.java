package com.team12.platform;

import static org.assertj.core.api.Assertions.assertThat;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import com.team12.platform.chat.lua.ChatAcceptanceService;
import com.team12.platform.common.exception.ApiExceptionHandler;
import com.team12.platform.room.repository.RoomQueryRepository;
import com.team12.platform.room.service.RoomQueryService;

class RuntimeProfileTest {
	@ParameterizedTest
	@CsvSource({"api, false", "chat, true"})
	void webRolesStartWithoutFlywayOrLocalWorkerModels(String role, boolean flywayRequested) {
		try (var app = new SpringApplicationBuilder(PlatformApplication.class)
			.profiles(role, "local")
			.run("--server.port=0", "--FLYWAY_ENABLED=" + flywayRequested)) {
			assertThat(app.getEnvironment().getActiveProfiles()).containsExactly(role, "local");
			assertThat(app.getEnvironment().getProperty("local.server.port")).isNotBlank();
			assertThat(app.getBeansOfType(Flyway.class)).isEmpty();
			assertThat(app.getBeansOfType(ApiExceptionHandler.class)).hasSize("api".equals(role) ? 1 : 0);
			assertChatAcceptance(app, "chat".equals(role));
			assertRoomQuery(app, true);
			assertNoLocalAiModels(app);
		}
	}

	@Test
	void localClassifierWorkerLoadsModelsWithoutWebServerOrFlyway() {
		try (var app = startWorker("persister", "classifier", "push", "local")) {
			assertWorkerIsolation(app);
			assertThat(app.getBeansOfType(ChatModel.class)).containsOnlyKeys("localChatModel");
			assertThat(app.getBeansOfType(EmbeddingModel.class)).containsOnlyKeys("localEmbeddingModel");
		}
	}

	@Test
	void workerWithoutLocalProfileDoesNotLoadLocalModels() {
		try (var app = startWorker("persister", "classifier", "push")) {
			assertWorkerIsolation(app);
			assertNoLocalAiModels(app);
		}
	}

	@Test
	void localWorkerWithoutClassifierDoesNotLoadLocalModels() {
		try (var app = startWorker("persister", "push", "local")) {
			assertWorkerIsolation(app);
			assertNoLocalAiModels(app);
		}
	}

	private ConfigurableApplicationContext startWorker(String... profiles) {
		return new SpringApplicationBuilder(PlatformApplication.class)
			.profiles(profiles)
			.run("--spring.main.web-application-type=none", "--FLYWAY_ENABLED=true");
	}

	private void assertWorkerIsolation(ConfigurableApplicationContext app) {
		var profiles = app.getEnvironment().getActiveProfiles();
		assertThat(profiles).contains("persister", "push").doesNotContain("api", "chat");
		assertThat(app.getEnvironment().getProperty("local.server.port")).isNull();
		assertThat(app.getBeansOfType(Flyway.class)).isEmpty();
		assertThat(app.getBeansOfType(ApiExceptionHandler.class)).isEmpty();
		assertChatAcceptance(app, false);
		assertRoomQuery(app, false);
	}

	private void assertNoLocalAiModels(ConfigurableApplicationContext app) {
		assertThat(app.getBeansOfType(ChatModel.class)).doesNotContainKey("localChatModel");
		assertThat(app.getBeansOfType(EmbeddingModel.class)).doesNotContainKey("localEmbeddingModel");
	}

	private void assertChatAcceptance(ConfigurableApplicationContext app, boolean registered) {
		assertThat(app.containsBean("acceptChatScript")).isEqualTo(registered);
		assertThat(app.getBeansOfType(ChatAcceptanceService.class)).hasSize(registered ? 1 : 0);
	}

	private void assertRoomQuery(ConfigurableApplicationContext app, boolean registered) {
		assertThat(app.getBeansOfType(RoomQueryService.class)).hasSize(registered ? 1 : 0);
		assertThat(app.getBeansOfType(RoomQueryRepository.class)).hasSize(registered ? 1 : 0);
	}
}
