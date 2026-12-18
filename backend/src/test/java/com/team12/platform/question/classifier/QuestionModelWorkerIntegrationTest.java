package com.team12.platform.question.classifier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@ActiveProfiles("classifier")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
	"spring.data.redis.database=12", "qkok.classifier.ai.max-concurrent-rooms=2"
})
@DirtiesContext
class QuestionModelWorkerIntegrationTest {
	private static final String SCHEMA = "question_worker_" + UUID.randomUUID().toString().replace("-", "");
	private static final GmsTestServer GMS = new GmsTestServer();
	private static final Duration WAIT_LIMIT = Duration.ofSeconds(8);

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private StringRedisTemplate redis;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.hikari.connection-init-sql", () -> "SET search_path TO " + SCHEMA + ", public");
		registry.add("qkok.ai.gms.enabled", () -> true);
		registry.add("qkok.ai.gms.api-key", () -> "gms-test");
		registry.add("qkok.ai.gms.base-url", GMS::baseUrl);
	}

	@AfterAll
	static void cleanUp() {
		GMS.close();
	}

	@BeforeEach
	void resetModel() {
		GMS.reset();
	}

	@Test
	void groupsCommittedRedisChatAutomaticallyWhileKeepingRedisPollingIndependent() {
		long participant = insertUser();
		long questionRoom = insertRoom(insertUser());
		long unrelatedRoom = insertRoom(insertUser());
		String questionStream = streamKey(questionRoom);
		String unrelatedStream = streamKey(unrelatedRoom);
		var releaseModel = new CountDownLatch(1);
		GMS.pauseChatUntil(releaseModel);
		try {
			publish(questionStream);
			publish(questionStream);
			await().atMost(WAIT_LIMIT).untilAsserted(() -> {
				assertThat(redis.opsForStream().groups(questionStream)).isNotEmpty();
				assertThat(pendingCount(questionStream)).isEqualTo(2);
			});
			assertThat(GMS.requests()).isEmpty();
			assertThat(stages(questionRoom)).isEmpty();

			String text = "행사 일정 확인해 주세요";
			saveChat(questionRoom, participant, text);
			await().atMost(WAIT_LIMIT).untilAsserted(() -> assertThat(GMS.requests()).hasSize(1));

			saveChat(unrelatedRoom, participant, "ㅋㅋㅋ");
			RecordId unrelatedId = publish(unrelatedStream);
			await().atMost(WAIT_LIMIT).untilAsserted(() -> {
				assertThat(redis.opsForStream().groups(unrelatedStream))
					.anySatisfy(group -> assertThat(group.lastDeliveredId()).isEqualTo(unrelatedId.getValue()));
				assertThat(pendingCount(unrelatedStream)).isZero();
			});
			assertThat(GMS.requests()).hasSize(1);

			releaseModel.countDown();
			await().atMost(WAIT_LIMIT).untilAsserted(() -> {
				assertThat(jdbc.queryForList("""
					SELECT q.stage, q.source, g.representative_text, g.asker_count
					FROM questions q JOIN question_groups g ON g.id = q.group_id
					WHERE q.chat_room_id = ?
					""", questionRoom))
					.containsExactly(Map.of("stage", "GROUPED", "source", "LLM", "representative_text", text,
						"asker_count", 1));
				assertThat(pendingCount(questionStream)).isZero();
			});
			assertThat(GMS.requests()).hasSize(2);
		} finally {
			releaseModel.countDown();
			redis.delete(List.of(questionStream, unrelatedStream));
		}
	}

	@Test
	void runsDifferentRoomsConcurrentlyAndWaitsForCapacityWithoutDispatchingTheSameRoomTwice() {
		long participant = insertUser();
		long firstRoom = insertRoom(insertUser());
		long secondRoom = insertRoom(insertUser());
		long thirdRoom = insertRoom(insertUser());
		String firstText = "첫 행사 일정 확인해 주세요";
		String secondText = "둘째 행사 일정 확인해 주세요";
		String thirdText = "셋째 행사 일정 확인해 주세요";
		var releaseFirst = new CountDownLatch(1);
		var releaseSecond = new CountDownLatch(1);
		var openGate = new CountDownLatch(0);
		var chatGates = Map.of(firstText, releaseFirst, secondText, releaseSecond);
		GMS.pauseChatUntil(body -> chatGates.getOrDefault(
			GmsTestServer.chatInputs(body).getFirst().path("text").stringValue(), openGate));

		try {
			saveAndPublish(firstRoom, participant, 1, firstText);
			await().atMost(WAIT_LIMIT).untilAsserted(() -> assertThat(chatInputs()).containsExactly(firstText));

			saveAndPublish(firstRoom, participant, 2, "행사 일정이 어떻게 되나요?");
			await().atMost(WAIT_LIMIT)
				.untilAsserted(() -> assertThat(stages(firstRoom)).containsExactly("CANDIDATE", "PENDING_EMBED"));
			await().atMost(WAIT_LIMIT).during(Duration.ofMillis(600)).untilAsserted(() -> {
				assertThat(GMS.requests()).hasSize(1);
				assertThat(stages(firstRoom)).containsExactly("CANDIDATE", "PENDING_EMBED");
			});

			saveAndPublish(secondRoom, participant, 1, secondText);
			await().atMost(WAIT_LIMIT)
				.untilAsserted(() -> assertThat(chatInputs()).containsExactly(firstText, secondText));

			saveAndPublish(thirdRoom, participant, 1, thirdText);
			await().atMost(WAIT_LIMIT).untilAsserted(() -> assertThat(stages(thirdRoom)).containsExactly("CANDIDATE"));
			await().atMost(WAIT_LIMIT).during(Duration.ofMillis(600))
				.untilAsserted(() -> assertThat(chatInputs()).containsExactly(firstText, secondText));

			releaseFirst.countDown();
			await().atMost(WAIT_LIMIT).untilAsserted(() -> {
				assertThat(chatInputs()).containsExactly(firstText, secondText, thirdText);
				assertThat(stages(firstRoom)).containsExactly("GROUPED", "GROUPED");
				assertThat(stages(secondRoom)).containsExactly("CANDIDATE");
				assertThat(stages(thirdRoom)).containsExactly("GROUPED");
			});

			releaseSecond.countDown();
			await().atMost(WAIT_LIMIT).untilAsserted(() -> assertThat(stages(secondRoom)).containsExactly("GROUPED"));
		} finally {
			releaseFirst.countDown();
			releaseSecond.countDown();
			redis.delete(List.of(streamKey(firstRoom), streamKey(secondRoom), streamKey(thirdRoom)));
		}
	}

	private List<String> chatInputs() {
		return GMS.requests().stream().filter(request -> request.body().has("messages"))
			.flatMap(request -> GmsTestServer.chatInputs(request.body()).stream())
			.map(input -> input.path("text").stringValue()).toList();
	}

	private List<String> stages(long roomId) {
		return jdbc.queryForList("SELECT stage FROM questions WHERE chat_room_id = ? ORDER BY chat_message_id",
			String.class, roomId);
	}

	private long insertUser() {
		return jdbc.queryForObject("""
			INSERT INTO users (provider, provider_subject, nickname) VALUES ('google', ?, '테스트 사용자') RETURNING id
			""", Long.class, UUID.randomUUID().toString());
	}

	private long insertRoom(long host) {
		return jdbc.queryForObject("""
			INSERT INTO chat_rooms (host_id, title, join_code, status)
			VALUES (?, '테스트 행사', LEFT(?, 20), 'LIVE') RETURNING id
			""", Long.class, host, UUID.randomUUID().toString());
	}

	private void saveChat(long roomId, long user, String text) {
		saveChat(roomId, user, 1, text);
	}

	private void saveChat(long roomId, long user, int sequence, String text) {
		jdbc.update("""
			INSERT INTO chat_messages (chat_room_id, chat_seq, user_id, content, client_msg_id, received_at)
			VALUES (?, ?, ?, ?, ?, clock_timestamp())
			""", roomId, sequence, user, text, "message-" + sequence);
	}

	private void saveAndPublish(long roomId, long user, int sequence, String text) {
		saveChat(roomId, user, sequence, text);
		redis.opsForStream().add(streamKey(roomId), Map.of("seq", Integer.toString(sequence)));
	}

	private static String streamKey(long roomId) {
		return "room:{%d}:chat".formatted(roomId);
	}

	private RecordId publish(String stream) {
		return redis.opsForStream().add(stream, Map.of("seq", "1"));
	}

	private long pendingCount(String stream) {
		return redis.opsForStream().pending(stream, QuestionChatStreamConsumer.GROUP).getTotalPendingMessages();
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class SchemaConfiguration {
		@Bean
		DisposableBean questionWorkerSchema(JdbcTemplate jdbc, DataSource source) {
			jdbc.execute("CREATE SCHEMA " + SCHEMA);
			jdbc.execute("CREATE EXTENSION IF NOT EXISTS vector WITH SCHEMA public");
			new ResourceDatabasePopulator(
				new ClassPathResource("db/migration/V2__create_core_schema.sql"),
				new ClassPathResource("db/migration/V3__add_question_classification_claims.sql"),
				new ClassPathResource("db/migration/V4__add_question_group_embeddings.sql")).execute(source);
			return () -> jdbc.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
		}
	}
}
