package com.team12.platform;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

@ActiveProfiles("api")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = "spring.flyway.enabled=true")
class LocalInfrastructureTest {
	@Autowired
	private JdbcTemplate database;

	@Autowired
	private RedisConnectionFactory redis;

	@Test
	void flywayEnablesPgvector() {
		var installed = database.queryForObject(
			"SELECT EXISTS (SELECT 1 FROM pg_extension WHERE extname = 'vector')", Boolean.class);

		assertThat(installed).isTrue();
	}

	@Test
	void redisRespondsToPing() {
		try (var connection = redis.getConnection()) {
			assertThat(connection.ping()).isEqualTo("PONG");
		}
	}
}
