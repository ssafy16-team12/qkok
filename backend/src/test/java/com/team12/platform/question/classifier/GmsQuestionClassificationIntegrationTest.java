package com.team12.platform.question.classifier;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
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

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@ActiveProfiles("classifier")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class GmsQuestionClassificationIntegrationTest {
	private static final String SCHEMA = "question_gms_" + UUID.randomUUID().toString().replace("-", "");
	private static final JsonMapper JSON = JsonMapper.builder().build();
	private static final HttpServer GMS = startServer();
	private static final List<Request> REQUESTS = new ArrayList<>();
	private static volatile int chatStatus;
	private static volatile boolean invalidClassification;
	private static volatile boolean invalidEmbedding;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private StoredChatQuestionService storedChat;

	@Autowired
	private GmsQuestionClassificationService classifier;

	private long host;
	private long participant;
	private long otherParticipant;
	private long room;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.hikari.connection-init-sql", () -> "SET search_path TO " + SCHEMA + ", public");
		registry.add("qkok.ai.gms.enabled", () -> true);
		registry.add("qkok.ai.gms.api-key", () -> "gms-test");
		registry.add("qkok.ai.gms.base-url", () -> "http://127.0.0.1:" + GMS.getAddress().getPort() + "/v1");
	}

	@BeforeAll
	static void migrate(
		@Autowired
		JdbcTemplate jdbc,
		@Autowired
		DataSource source) {
		jdbc.execute("CREATE SCHEMA " + SCHEMA);
		jdbc.execute("CREATE EXTENSION IF NOT EXISTS vector WITH SCHEMA public");
		new ResourceDatabasePopulator(
			new ClassPathResource("db/migration/V2__create_core_schema.sql"),
			new ClassPathResource("db/migration/V3__add_question_classification_claims.sql"),
			new ClassPathResource("db/migration/V4__add_question_group_embeddings.sql")).execute(source);
	}

	@AfterAll
	static void stop(
		@Autowired
		JdbcTemplate jdbc) {
		GMS.stop(0);
		jdbc.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
	}

	@BeforeEach
	void prepareRoom() {
		synchronized (REQUESTS) {
			REQUESTS.clear();
		}
		chatStatus = 200;
		invalidClassification = false;
		invalidEmbedding = false;
		host = insertUser();
		participant = insertUser();
		otherParticipant = insertUser();
		room = insertRoom();
	}

	@Test
	void groupsStoredQuestionsUsingBothModelsAndPreservesOriginalText() {
		assertThat(storedChat.register(room, 1)).isFalse();
		long first = saveAndRegister(1, participant, "문의 sample@example.com 행사 일정 확인해 주세요");
		long second = saveAndRegister(2, otherParticipant, "행사 일정은 언제인가요?");
		long rejected = saveAndRegister(3, participant, "응원합니다 오늘도 최고");
		long repeatedAsker = saveAndRegister(4, participant, "행사 일정을 알려주세요");
		long unrelated = saveAndRegister(5, participant, "주차는 가능한가요?");
		long hostChat = saveAndRegister(6, host, "호스트 채팅인가요?");
		long ignored = saveAndRegister(7, participant, "ㅋㅋㅋ");

		classifier.processRoom(room);

		long group = questionGroupId(first);
		assertThat(questionGroupId(second)).isEqualTo(group);
		assertThat(questionGroupId(repeatedAsker)).isEqualTo(group);
		assertThat(questionGroupId(unrelated)).isNotEqualTo(group);
		assertThat(stage(rejected)).isEqualTo("REJECTED");
		assertThat(stage(first)).isEqualTo("GROUPED");
		assertThat(source(first)).isEqualTo("LLM");
		assertThat(source(second)).isEqualTo("RULE");
		assertThat(stage(hostChat)).isNull();
		assertThat(stage(ignored)).isNull();
		assertThat(jdbc.queryForMap("""
			SELECT asker_count, representative_text FROM question_groups WHERE id = ?
			""", group)).containsEntry("asker_count", 2)
			.containsEntry("representative_text", "문의 sample@example.com 행사 일정 확인해 주세요");

		assertThat(storedChat.register(room, 1)).isTrue();
		classifier.processRoom(room);
		assertThat(
			jdbc.queryForObject("SELECT COUNT(*) FROM questions WHERE chat_message_id = ?", Integer.class, first))
			.isEqualTo(1);
		assertThat(requests()).hasSize(2);
		var chat = requests().getFirst();
		var embed = requests().getLast();
		assertThat(chat.authorization()).isEqualTo("Bearer gms-test");
		assertThat(embed.authorization()).isEqualTo("Bearer gms-test");
		assertThat(chat.body().path("model").stringValue()).isEqualTo("gpt-4o-mini");
		assertThat(chat.body().path("response_format").path("json_schema").path("strict").booleanValue()).isTrue();
		assertThat(chat.body().path("messages").get(0).path("content").stringValue()).contains("정확히 3건");
		assertThat(chatInputs(chat.body()).get(0).path("text").stringValue())
			.contains("[이메일]").doesNotContain("sample@example.com");
		assertThat(chatInputs(chat.body()).toString()).doesNotContain("언제인가요?");
		assertThat(embed.body().path("model").stringValue()).isEqualTo("text-embedding-3-small");
		assertThat(embed.body().path("dimensions").intValue()).isEqualTo(1536);
		assertThat(embed.body().path("input").toString()).contains("[이메일]").doesNotContain("sample@example.com", "응원");
	}

	@Test
	void appliesAtMostFivePerStageAndDefersRemainingQuestions() {
		for (int sequence = 1; sequence <= 6; sequence++) {
			saveAndRegister(sequence, participant, "행사 일정 확인해 주세요 " + sequence);
		}

		classifier.processRoom(room);

		assertThat(chatInputs(requests().getFirst().body())).hasSize(5);
		assertThat(requests().getLast().body().path("input")).hasSize(5);
		assertThat(jdbc.queryForObject("""
			SELECT COUNT(*) FROM questions WHERE chat_room_id = ? AND stage = 'CANDIDATE'
			""", Integer.class, room)).isEqualTo(1);
		classifier.processRoom(room);
		assertThat(jdbc.queryForObject("""
			SELECT COUNT(*) FROM questions WHERE chat_room_id = ? AND stage = 'GROUPED'
			""", Integer.class, room)).isEqualTo(6);
	}

	@Test
	void keepsCandidatesWhenProviderReturnsDuplicateIds() {
		long first = saveAndRegister(1, participant, "행사 일정 확인해 주세요");
		long second = saveAndRegister(2, participant, "주차 확인해 주세요");
		invalidClassification = true;

		classifier.processRoom(room);

		assertThat(stage(first)).isEqualTo("CANDIDATE");
		assertThat(stage(second)).isEqualTo("CANDIDATE");
		assertThat(lastError(first)).isEqualTo("RESPONSE_FORMAT");
		assertThat(lastError(second)).isEqualTo("RESPONSE_FORMAT");
		assertThat(requests()).hasSize(1);
	}

	@Test
	void recordsRateLimitAndLeavesRetrySchedulingToClassificationWorker() {
		long message = saveAndRegister(1, participant, "행사 일정 확인해 주세요");
		chatStatus = 429;

		classifier.processRoom(room);

		assertThat(stage(message)).isEqualTo("CANDIDATE");
		assertThat(lastError(message)).isEqualTo("TRANSIENT");
		assertThat(requests()).hasSize(1);
	}

	@Test
	void keepsPendingQuestionWhenProviderReturnsWrongDimensions() {
		long message = saveAndRegister(1, participant, "행사 일정은 언제인가요?");
		invalidEmbedding = true;

		classifier.processRoom(room);

		assertThat(stage(message)).isEqualTo("PENDING_EMBED");
		assertThat(lastError(message)).isEqualTo("RESPONSE_FORMAT");
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM question_groups WHERE chat_room_id = ?",
			Integer.class, room)).isZero();
	}

	@Test
	void excludesAnsweredGroupsAndGroupsInOtherRooms() {
		long first = saveAndRegister(1, participant, "행사 일정은 언제인가요?");
		classifier.processRoom(room);
		long answeredGroup = questionGroupId(first);
		jdbc.update("UPDATE question_groups SET status = 'ANSWERED' WHERE id = ?", answeredGroup);

		long second = saveAndRegister(2, participant, "행사 일정은 언제인가요?");
		classifier.processRoom(room);
		assertThat(questionGroupId(second)).isNotEqualTo(answeredGroup);

		room = insertRoom();
		long third = saveAndRegister(1, participant, "행사 일정은 언제인가요?");
		classifier.processRoom(room);
		assertThat(questionGroupId(third)).isNotIn(answeredGroup, questionGroupId(second));
	}

	private long insertUser() {
		return jdbc.queryForObject("""
			INSERT INTO users (provider, provider_subject, nickname) VALUES ('google', ?, '참여자') RETURNING id
			""", Long.class, UUID.randomUUID().toString());
	}

	private long insertRoom() {
		return jdbc.queryForObject("""
			INSERT INTO chat_rooms (host_id, title, join_code, status)
			VALUES (?, '테스트 행사', LEFT(?, 20), 'LIVE') RETURNING id
			""", Long.class, host, UUID.randomUUID().toString());
	}

	private long saveAndRegister(int sequence, long user, String text) {
		long message = jdbc.queryForObject("""
			INSERT INTO chat_messages (chat_room_id, chat_seq, user_id, content, client_msg_id, received_at)
			VALUES (?, ?, ?, ?, ?, clock_timestamp()) RETURNING id
			""", Long.class, room, sequence, user, text, "message-" + sequence);
		assertThat(storedChat.register(room, sequence)).isTrue();
		return message;
	}

	private String stage(long message) {
		return jdbc.query("SELECT stage FROM questions WHERE chat_message_id = ?",
			(row, index) -> row.getString(1), message).stream().findFirst().orElse(null);
	}

	private String source(long message) {
		return jdbc.queryForObject("SELECT source FROM questions WHERE chat_message_id = ?", String.class, message);
	}

	private String lastError(long message) {
		return jdbc.queryForObject("SELECT last_error_code FROM questions WHERE chat_message_id = ?", String.class,
			message);
	}

	private long questionGroupId(long message) {
		return jdbc.queryForObject("SELECT group_id FROM questions WHERE chat_message_id = ?", Long.class, message);
	}

	private static HttpServer startServer() {
		try {
			HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
			server.createContext("/v1/chat/completions", exchange -> respond(exchange, true));
			server.createContext("/v1/embeddings", exchange -> respond(exchange, false));
			server.start();
			return server;
		} catch (IOException exception) {
			throw new UncheckedIOException(exception);
		}
	}

	private static List<Request> requests() {
		synchronized (REQUESTS) {
			return List.copyOf(REQUESTS);
		}
	}

	private static void respond(HttpExchange exchange, boolean chat) throws IOException {
		try (exchange) {
			JsonNode body = JSON.readTree(exchange.getRequestBody());
			synchronized (REQUESTS) {
				REQUESTS.add(new Request(body, exchange.getRequestHeaders().getFirst("Authorization")));
			}
			int status = chat ? chatStatus : 200;
			JsonNode response = status == 429 ? JSON.readTree("""
				{"error":{"message":"rate limit","type":"rate_limit_error","code":"rate_limit_exceeded"}}
				""") : chat ? classifications(body) : embeddings(body);
			byte[] data = response.toString().getBytes(StandardCharsets.UTF_8);
			exchange.getResponseHeaders().set("Content-Type", "application/json");
			exchange.sendResponseHeaders(status, data.length);
			exchange.getResponseBody().write(data);
		}
	}

	private static JsonNode classifications(JsonNode body) {
		var inputs = chatInputs(body);
		var inner = JSON.createObjectNode();
		var results = inner.putArray("results");
		for (JsonNode input : inputs.reversed()) {
			results.addObject().put("id", invalidClassification ? 1 : input.path("id").intValue())
				.put("isQuestion", !input.path("text").stringValue().contains("응원"));
		}
		var response = JSON.createObjectNode().put("id", "chatcmpl-test").put("object", "chat.completion")
			.put("created", 1).put("model", "gpt-4o-mini");
		response.putArray("choices").addObject().put("index", 0).put("finish_reason", "stop")
			.putObject("message").put("role", "assistant").put("content", inner.toString());
		return response;
	}

	private static List<JsonNode> chatInputs(JsonNode body) {
		return List.copyOf(JSON.readTree(body.path("messages").get(1).path("content").stringValue()).values());
	}

	private static JsonNode embeddings(JsonNode body) {
		var response = JSON.createObjectNode().put("object", "list").put("model", "text-embedding-3-small");
		response.putObject("usage").put("prompt_tokens", 5).put("total_tokens", 5);
		var data = response.putArray("data");
		var inputs = body.path("input");
		for (int index = inputs.size() - 1; index >= 0; index--) {
			var embedding = data.addObject().put("object", "embedding").put("index", index).putArray("embedding");
			int hot = inputs.get(index).stringValue().contains("주차") ? 1 : 0;
			int dimensions = invalidEmbedding ? 2 : 1536;
			for (int coordinate = 0; coordinate < dimensions; coordinate++) {
				embedding.add(hot == coordinate ? 1.0 : 0.0);
			}
		}
		return response;
	}

	private record Request(JsonNode body, String authorization) {
	}
}
