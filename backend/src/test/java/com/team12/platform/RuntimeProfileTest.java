package com.team12.platform;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.jdbc.health.DataSourceHealthIndicator;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

import com.team12.platform.chat.lua.ChatAcceptanceService;
import com.team12.platform.chat.ws.TestJwt;
import com.team12.platform.common.exception.ApiExceptionHandler;
import com.team12.platform.common.realtime.RoomEventPublisher;
import com.team12.platform.giveaway.api.BoardController;
import com.team12.platform.giveaway.api.CouponController;
import com.team12.platform.giveaway.api.GiveawayController;
import com.team12.platform.giveaway.api.WinnerCouponController;
import com.team12.platform.giveaway.coupon.CouponImageRetentionWorker;
import com.team12.platform.giveaway.selection.FirstComeJudge;
import com.team12.platform.giveaway.selection.RandomDrawWorker;
import com.team12.platform.giveaway.service.ActiveGiveawayService;
import com.team12.platform.giveaway.service.CouponRetentionService;
import com.team12.platform.giveaway.service.GiveawayRecoveryService;
import com.team12.platform.ops.ChatRecoveryService;
import com.team12.platform.persist.ChatBatchPersister;
import com.team12.platform.persist.ChatPersistProgress;
import com.team12.platform.persist.ChatPersistWorker;
import com.team12.platform.question.classifier.QuestionClassificationBatchService;
import com.team12.platform.question.draft.AnswerDraftService;
import com.team12.platform.question.repository.QuestionGroupRepository;
import com.team12.platform.question.repository.UnassignedQuestionRepository;
import com.team12.platform.question.service.QuestionGroupService;
import com.team12.platform.question.service.UnassignedQuestionService;
import com.team12.platform.room.repository.RoomQueryRepository;
import com.team12.platform.room.service.RoomQueryService;

class RuntimeProfileTest {

	private static final TestJwt JWT = TestJwt.create();

	@ParameterizedTest
	@CsvSource({"api, false", "chat, true"})
	void webRolesStartWithoutFlywayOrLocalWorkerModels(String role, boolean flywayRequested) {
		try (var app = new SpringApplicationBuilder(PlatformApplication.class)
			.profiles(role, "local")
			.run(webRoleArguments(flywayRequested))) {
			assertThat(app.getEnvironment().getActiveProfiles()).containsExactly(role, "local");
			assertThat(app.getEnvironment().getProperty("local.server.port")).isNotBlank();
			assertThat(app.getBeansOfType(Flyway.class)).isEmpty();
			assertThat(app.containsBean("questionRecoveryRunner")).isFalse();
			assertThat(app.containsBean("springSecurityFilterChain")).isFalse();
			assertThat(app.getBeansOfType(ApiExceptionHandler.class)).hasSize("api".equals(role) ? 1 : 0);
			assertThat(app.getBeansOfType(ChatBatchPersister.class)).isEmpty();
			assertThat(app.getBeansOfType(ChatPersistWorker.class)).isEmpty();
			assertThat(app.containsBean("chatStreamCleanupWorker")).isFalse();
			assertThat(app.getBeansOfType(ChatPersistProgress.class)).isEmpty();
			assertChatAcceptance(app, "chat".equals(role));
			assertRoomQuery(app, true);
			assertThat(app.containsBean("answerService")).isEqualTo("api".equals(role));
			assertThat(app.containsBean("answerRepository")).isEqualTo("api".equals(role));
			assertEndServices(app, "api".equals(role));
			assertThat(app.containsBean("chatWebSocketConfiguration")).isEqualTo("chat".equals(role));
			assertThat(app.containsBean("chatSessionRegistry")).isEqualTo("chat".equals(role));
			assertThat(app.containsBean("chatSessionExpiryExecutor")).isEqualTo("chat".equals(role));
			assertThat(app.containsBean("chatBroadcaster")).isEqualTo("chat".equals(role));
			assertThat(app.containsBean("chatBroadcastExecutor")).isEqualTo("chat".equals(role));
			assertThat(app.containsBean("chatMessageController")).isEqualTo("chat".equals(role));
			assertThat(app.containsBean("roomStatusCache")).isEqualTo("chat".equals(role));
			assertThat(app.containsBean("pushWorker")).isFalse();
			assertThat(app.containsBean("pushController")).isEqualTo("api".equals(role));
			assertThat(app.containsBean("notificationController")).isEqualTo("api".equals(role));
			assertThat(app.getBeansOfType(QuestionClassificationBatchService.class)).isEmpty();
			assertThat(app.containsBean("myQuestionRepository")).isEqualTo("api".equals(role));
			assertThat(app.containsBean("myQuestionService")).isEqualTo("api".equals(role));
			assertThat(app.containsBean("questionModelTaskScheduler")).isFalse();
			assertThat(app.containsBean("questionFailureAlerts"))
				.isEqualTo(app.getEnvironment().matchesProfiles("classifier"));
			assertThat(app.getBeansOfType(QuestionGroupRepository.class)).hasSize("api".equals(role) ? 1 : 0);
			assertThat(app.getBeansOfType(UnassignedQuestionRepository.class)).hasSize("api".equals(role) ? 1 : 0);
			assertThat(app.getBeansOfType(UnassignedQuestionService.class)).hasSize("api".equals(role) ? 1 : 0);
			assertThat(app.getBeansOfType(QuestionGroupService.class)).hasSize("api".equals(role) ? 1 : 0);
			assertThat(app.getBeansOfType(ActiveGiveawayService.class)).hasSize("api".equals(role) ? 1 : 0);
			assertThat(app.getBeansOfType(CouponController.class)).hasSize("api".equals(role) ? 1 : 0);
			assertThat(app.getBeansOfType(GiveawayController.class)).hasSize("api".equals(role) ? 1 : 0);
			assertThat(app.getBeansOfType(FirstComeJudge.class)).isEmpty();
			assertThat(app.getBeansOfType(RandomDrawWorker.class)).isEmpty();
			assertThat(app.getBeansOfType(BoardController.class)).hasSize("api".equals(role) ? 1 : 0);
			assertThat(app.getBeansOfType(WinnerCouponController.class)).hasSize("api".equals(role) ? 1 : 0);
			assertThat(app.getBeansOfType(CouponRetentionService.class)).isEmpty();
			assertThat(app.getBeansOfType(RoomEventPublisher.class)).hasSize("api".equals(role) ? 1 : 0);
			assertThat(app.containsBean("roomEventListenerContainer")).isEqualTo("chat".equals(role));
			assertThat(app.getBeansOfType(ChatRecoveryService.class)).isEmpty();
			assertThat(app.getBeansOfType(GiveawayRecoveryService.class)).isEmpty();
			assertNoLocalAiModels(app);
		}
	}

	@ParameterizedTest
	@CsvSource({"api", "chat"})
	void answerDraftRegistersOnlyInApiAndKeepsPostgresAsDefault(String role) {
		var arguments = new ArrayList<>(List.of(webRoleArguments(false)));
		arguments.add("--qkok.answer-draft.enabled=true");
		try (var app = new SpringApplicationBuilder(PlatformApplication.class)
			.profiles(role, "local")
			.run(arguments.toArray(String[]::new))) {
			boolean api = "api".equals(role);
			assertThat(app.getBeansOfType(AnswerDraftService.class)).hasSize(api ? 1 : 0);
			assertThat(app.containsBean("answerDraftDataSource")).isEqualTo(api);
			assertThat(app.containsBean("answerDraftSqlSessionFactory")).isEqualTo(api);
			assertThat(app.containsBean("answerDraftMapper")).isEqualTo(api);
			// FLYWAY_ENABLED=false면 MySQL 마이그레이션도 하지 않는다.
			assertThat(app.containsBean("answerDraftFlyway")).isFalse();
			// MySQL 빈이 생겨도 기존 PostgreSQL DataSource, 트랜잭션 관리자, JdbcClient는 그대로 자동 구성된다.
			var postgres = app.getBean("dataSource", DataSource.class);
			assertThat(app.getBean(DataSource.class)).isSameAs(postgres);
			assertThat(app.getBean(DataSourceTransactionManager.class).getDataSource()).isSameAs(postgres);
			assertThat(app.getBeansOfType(JdbcClient.class)).hasSize(1);
			// MySQL 장애가 API 상태 점검을 DOWN으로 만들지 않게 PostgreSQL만 검사한다.
			if (api) {
				assertThat(app.getBeansOfType(DataSourceHealthIndicator.class)).containsOnlyKeys("dbHealthIndicator");
			}
			assertNoLocalAiModels(app);
		}
	}

	@Test
	void workerIgnoresAnswerDraftSetting() {
		try (var app = new SpringApplicationBuilder(PlatformApplication.class)
			.profiles("persister", "classifier", "push", "local")
			.run("--spring.main.web-application-type=none", "--FLYWAY_ENABLED=true",
				"--qkok.answer-draft.enabled=true")) {
			assertThat(app.getBeansOfType(AnswerDraftService.class)).isEmpty();
			assertThat(app.containsBean("answerDraftDataSource")).isFalse();
			assertThat(app.containsBean("answerDraftFlyway")).isFalse();
			assertThat(app.getBeansOfType(ChatModel.class)).containsOnlyKeys("localChatModel");
		}
	}

	@Test
	void localClassifierWorkerLoadsModelsWithoutWebServerOrFlyway() {
		try (var app = startWorker("persister", "classifier", "push", "local")) {
			assertWorkerIsolation(app);
			assertThat(app.getBeansOfType(ChatModel.class)).containsOnlyKeys("localChatModel");
			assertThat(app.getBeansOfType(EmbeddingModel.class)).containsOnlyKeys("localEmbeddingModel");
			assertThat(app.getBeansOfType(QuestionClassificationBatchService.class)).hasSize(1);
			assertThat(app.containsBean("questionModelTaskScheduler")).isFalse();
			assertThat(app.containsBean("questionFailureAlerts"))
				.isEqualTo(app.getEnvironment().matchesProfiles("classifier"));
		}
	}

	@Test
	void workerWithoutLocalProfileDoesNotLoadLocalModels() {
		try (var app = startWorker("persister", "classifier", "push")) {
			assertWorkerIsolation(app);
			assertNoLocalAiModels(app);
			assertThat(app.containsBean("questionModelTaskScheduler")).isFalse();
			assertThat(app.containsBean("questionFailureAlerts"))
				.isEqualTo(app.getEnvironment().matchesProfiles("classifier"));
		}
	}

	@Test
	void localWorkerWithoutClassifierDoesNotLoadLocalModels() {
		try (var app = startWorker("persister", "push", "local")) {
			assertWorkerIsolation(app);
			assertNoLocalAiModels(app);
			assertThat(app.getBeansOfType(QuestionClassificationBatchService.class)).isEmpty();
		}
	}

	@Test
	void redisRecoveryToolLoadsOnlyRecoveryStepsWithoutWorkersOrWebServer() {
		try (var app = new SpringApplicationBuilder(PlatformApplication.class)
			.profiles("redis-recovery")
			.run("--spring.main.web-application-type=none", "--FLYWAY_ENABLED=true",
				"--qkok.redis-recovery.runner.enabled=false")) {
			assertThat(app.getEnvironment().getProperty("local.server.port")).isNull();
			assertThat(app.getBeansOfType(ChatRecoveryService.class)).hasSize(1);
			assertThat(app.getBeansOfType(GiveawayRecoveryService.class)).hasSize(1);
			assertThat(app.getBeansOfType(RoomEventPublisher.class)).hasSize(1);
			assertThat(app.getBeansOfType(ChatPersistProgress.class)).hasSize(1);
			assertThat(app.getBeansOfType(ChatPersistWorker.class)).isEmpty();
			assertThat(app.getBeansOfType(ChatBatchPersister.class)).isEmpty();
			assertThat(app.getBeansOfType(FirstComeJudge.class)).isEmpty();
			assertThat(app.getBeansOfType(RandomDrawWorker.class)).isEmpty();
			assertThat(app.getBeansOfType(QuestionClassificationBatchService.class)).isEmpty();
			assertThat(app.getBeansOfType(ApiExceptionHandler.class)).isEmpty();
			assertThat(app.getBeansOfType(GiveawayController.class)).isEmpty();
			assertThat(app.containsBean("roomEventListenerContainer")).isFalse();
			assertChatAcceptance(app, false);
		}
	}

	private static String[] webRoleArguments(boolean flywayRequested) {
		List<String> arguments = new ArrayList<>(List.of(
			"--server.port=0", "--qkok.chat.logout-listener-enabled=false",
			"--FLYWAY_ENABLED=" + flywayRequested,
			"--qkok.chat.allowed-origins=https://qkok.example"));
		JWT.properties().forEach((name, value) -> arguments.add("--" + name + "=" + value));
		return arguments.toArray(String[]::new);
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
		assertThat(app.containsBean("questionRecoveryRunner")).isFalse();
		assertThat(app.getBeansOfType(ApiExceptionHandler.class)).isEmpty();
		assertThat(app.getBeansOfType(ChatBatchPersister.class)).hasSize(1);
		assertThat(app.getBeansOfType(ChatPersistWorker.class)).hasSize(1);
		assertThat(app.containsBean("chatStreamCleanupWorker")).isTrue();
		assertThat(app.getBeansOfType(ChatPersistProgress.class)).hasSize(1);
		assertChatAcceptance(app, false);
		assertRoomQuery(app, false);
		assertThat(app.containsBean("answerService")).isFalse();
		assertThat(app.containsBean("answerRepository")).isFalse();
		assertEndServices(app, false);
		assertThat(app.containsBean("chatWebSocketConfiguration")).isFalse();
		assertThat(app.containsBean("chatSessionRegistry")).isFalse();
		assertThat(app.containsBean("chatSessionExpiryExecutor")).isFalse();
		assertThat(app.containsBean("pushWorker")).isTrue();
		assertThat(app.containsBean("pushWorkerExecutor")).isTrue();
		assertThat(app.containsBean("pushController")).isFalse();
		assertThat(app.containsBean("myQuestionRepository")).isFalse();
		assertThat(app.containsBean("myQuestionService")).isFalse();
		assertThat(app.getBeansOfType(QuestionGroupRepository.class)).isEmpty();
		assertThat(app.getBeansOfType(UnassignedQuestionRepository.class)).isEmpty();
		assertThat(app.getBeansOfType(UnassignedQuestionService.class)).isEmpty();
		assertThat(app.getBeansOfType(QuestionGroupService.class)).isEmpty();
		assertThat(app.getBeansOfType(ActiveGiveawayService.class)).isEmpty();
		assertThat(app.getBeansOfType(CouponController.class)).isEmpty();
		assertThat(app.getBeansOfType(GiveawayController.class)).isEmpty();
		assertThat(app.getBeansOfType(FirstComeJudge.class)).hasSize(1);
		assertThat(app.getBeansOfType(RandomDrawWorker.class)).hasSize(1);
		assertThat(app.getBeansOfType(BoardController.class)).isEmpty();
		assertThat(app.getBeansOfType(WinnerCouponController.class)).isEmpty();
		assertThat(app.getBeansOfType(CouponRetentionService.class)).hasSize(1);
		assertThat(app.getBeansOfType(RoomEventPublisher.class)).hasSize(1);
		assertThat(app.containsBean("roomEventListenerContainer")).isFalse();
		assertThat(app.getBeansOfType(ChatRecoveryService.class)).isEmpty();
		assertThat(app.getBeansOfType(GiveawayRecoveryService.class)).isEmpty();
		// 쿠폰 저장소를 켜지 않은 Worker는 정리 작업을 예약하지 않는다.
		assertThat(app.getBeansOfType(CouponImageRetentionWorker.class)).isEmpty();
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

	private void assertEndServices(ConfigurableApplicationContext app, boolean enabled) {
		assertThat(app.containsBean("roomEndService")).isEqualTo(enabled);
		assertThat(app.containsBean("chatClosureService")).isEqualTo(enabled);
		assertThat(app.containsBean("giveawayClosureService")).isEqualTo(enabled);
	}
}
