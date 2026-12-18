package com.team12.platform.auth.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@ActiveProfiles("api")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = "FLYWAY_ENABLED=false")
class AuthAccountDatabaseTest {
	private static final String SCHEMA = "auth_login_" + UUID.randomUUID().toString().replace("-", "");

	@Autowired
	private AuthAccountService accounts;

	@Autowired
	private JdbcTemplate database;

	@DynamicPropertySource
	static void configureSchema(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.hikari.schema", () -> SCHEMA);
	}

	@BeforeAll
	static void createSchema(
		@Autowired
		JdbcTemplate database,
		@Autowired
		DataSource dataSource) {
		database.execute("CREATE SCHEMA " + SCHEMA);
		new ResourceDatabasePopulator(new ClassPathResource("db/migration/V2__create_core_schema.sql"))
			.execute(dataSource);
	}

	@AfterAll
	static void dropSchema(
		@Autowired
		JdbcTemplate database) {
		database.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
	}

	@Test
	void reusesAnExistingAccountAndNickname() {
		long original = accounts.signInWithGoogle("repeat-login", " 첫 닉네임 ");

		assertThat(accounts.signInWithGoogle("repeat-login", "새 Google 이름")).isEqualTo(original);
		assertThat(accounts.currentUser(original)).hasValueSatisfying(user -> {
			assertThat(user.nickname()).isEqualTo("첫 닉네임");
			assertThat(user.provider()).isEqualTo("google");
		});
	}

	@Test
	void concurrentGoogleLoginsReturnTheSameUser() throws Exception {
		var start = new CyclicBarrier(2);
		try (var workers = Executors.newFixedThreadPool(2)) {
			var first = workers.submit(() -> {
				start.await(5, TimeUnit.SECONDS);
				return accounts.signInWithGoogle("concurrent-login", null);
			});
			var second = workers.submit(() -> {
				start.await(5, TimeUnit.SECONDS);
				return accounts.signInWithGoogle("concurrent-login", null);
			});
			long id = first.get(10, TimeUnit.SECONDS);
			assertThat(second.get(10, TimeUnit.SECONDS)).isEqualTo(id);
			assertThat(accounts.currentUser(id))
				.hasValueSatisfying(user -> assertThat(user.nickname()).isEqualTo("큐콕 사용자"));
		}
		assertThat(database.queryForObject("SELECT count(*) FROM users WHERE provider_subject = ?", Integer.class,
			"concurrent-login")).isEqualTo(1);
	}
}
