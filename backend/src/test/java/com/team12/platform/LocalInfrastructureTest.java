package com.team12.platform;

import static org.assertj.core.api.Assertions.assertThat;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

@ActiveProfiles("api")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = "FLYWAY_ENABLED=true")
class LocalInfrastructureTest {
	@Autowired
	private Flyway flyway;

	@Autowired
	private JdbcTemplate database;

	@Autowired
	private RedisConnectionFactory redis;

	@Test
	void flywayEnablesPgvector() {
		var installed = database.queryForObject(
			"SELECT EXISTS (SELECT 1 FROM pg_extension WHERE extname = 'vector')", Boolean.class);

		assertThat(installed).isTrue();
		assertThat(flyway.info().applied())
			.anyMatch(migration -> migration.getScript().equals("V1__enable_pgvector.sql"));
	}

	@Test
	void redisRespondsToPing() {
		try (var connection = redis.getConnection()) {
			assertThat(connection.ping()).isEqualTo("PONG");
		}
	}
}
