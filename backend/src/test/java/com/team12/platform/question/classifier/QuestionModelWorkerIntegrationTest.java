package com.team12.platform.question.classifier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.ArrayList;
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
import org.springframework.transaction.support.TransactionTemplate;

@ActiveProfiles("classifier")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = "spring.data.redis.database=12")
@DirtiesContext
class QuestionModelWorkerIntegrationTest {
	private static final String SCHEMA = "question_worker_" + UUID.randomUUID().toString().replace("-", "");
	private static final GmsTestServer GMS = new GmsTestServer();
	private static final Duration WAIT_LIMIT = Duration.ofSeconds(8);

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private StringRedisTemplate redis;

	@Autowired
	private StoredChatQuestionService storedChat;

	@Autowired
	private TransactionTemplate transactions;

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
	void automaticallyReviewsLargeRoomAndKeepsLegacyRoomSeparate() {
		long host = insertUser();
		long room = insertRoom(host);
		long legacy = insertRoom(host);
		long user = insertUser();
		GMS.respondToReview(body -> "{\"q1\":1}");
		jdbc.update("UPDATE chat_rooms SET embedding_profile=? WHERE id=?", GmsEmbeddingProfile.LARGE.getProfileId(),
			room);
		for (long id : List.of(room, legacy)) {
			saveAndPublish(id, user, 1, "자료 배포 일정은 언제인가요?");
			saveAndPublish(id, user, 2, "자료 공유 일정은 언제인가요?");
		}
		await().atMost(WAIT_LIMIT).untilAsserted(() -> {
			assertThat(stages(room)).containsExactly("GROUPED", "GROUPED");
			assertThat(stages(legacy)).containsExactly("GROUPED", "GROUPED");
		});
		assertThat(jdbc.queryForObject("SELECT count(DISTINCT group_id) FROM questions WHERE chat_room_id=?",
			Integer.class, room)).isOne();
		assertThat(jdbc.queryForObject("SELECT count(DISTINCT group_id) FROM questions WHERE chat_room_id=?",
			Integer.class, legacy)).isEqualTo(2);
		assertThat(jdbc.queryForObject("""
			SELECT count(*) FROM questions q JOIN chat_rooms r ON r.id=q.chat_room_id WHERE r.id IN (?,?)
				AND q.embedding_profile=r.embedding_profile AND q.claim_token IS NULL
			""", Integer.class, room, legacy)).isEqualTo(4);
		assertThat(GMS.requests().stream().filter(r -> r.body().has("messages"))).hasSize(1);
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
	void runsFourRoomsByDefaultAndStartsTheFifthWhenOneFinishes() {
		long participant = insertUser();
		long host = insertUser();
		var rooms = List.of(insertRoom(host), insertRoom(host), insertRoom(host), insertRoom(host), insertRoom(host));
		var texts = List.of("첫 행사 일정 확인해 주세요", "둘째 행사 일정 확인해 주세요", "셋째 행사 일정 확인해 주세요",
			"넷째 행사 일정 확인해 주세요", "다섯째 행사 일정 확인해 주세요");
		var releaseFirst = new CountDownLatch(1);
		var releaseOthers = new CountDownLatch(1);
		var openGate = new CountDownLatch(0);
		var chatGates = Map.of(texts.getFirst(), releaseFirst, texts.getLast(), openGate);
		GMS.pauseChatUntil(body -> chatGates.getOrDefault(
			GmsTestServer.chatInputs(body).getFirst().path("text").stringValue(), releaseOthers));

		try {
			for (int index = 0; index < 4; index++) {
				saveAndPublish(rooms.get(index), participant, 1, texts.get(index));
			}
			await().atMost(WAIT_LIMIT)
				.untilAsserted(() -> assertThat(chatInputs()).containsExactlyInAnyOrderElementsOf(texts.subList(0, 4)));

			saveAndPublish(rooms.getLast(), participant, 1, texts.getLast());
			await().atMost(WAIT_LIMIT)
				.untilAsserted(() -> assertThat(stages(rooms.getLast())).containsExactly("CANDIDATE"));
			await().atMost(WAIT_LIMIT).during(Duration.ofMillis(600))
				.untilAsserted(() -> assertThat(chatInputs()).hasSize(4));

			releaseFirst.countDown();
			await().atMost(WAIT_LIMIT).untilAsserted(() -> {
				assertThat(chatInputs()).containsExactlyInAnyOrderElementsOf(texts);
				assertThat(stages(rooms.getFirst())).containsExactly("GROUPED");
				assertThat(stages(rooms.getLast())).containsExactly("GROUPED");
				for (long room : rooms.subList(1, 4)) {
					assertThat(stages(room)).containsExactly("CANDIDATE");
				}
			});

			releaseOthers.countDown();
			await().atMost(WAIT_LIMIT).untilAsserted(() -> {
				for (long room : rooms) {
					assertThat(stages(room)).containsExactly("GROUPED");
				}
			});
		} finally {
			releaseFirst.countDown();
			releaseOthers.countDown();
			redis.delete(rooms.stream().map(QuestionModelWorkerIntegrationTest::streamKey).toList());
		}
	}

	@Test
	void lockedRoomDoesNotBlockDispatchToAnotherRoom() {
		long blocked = insertRoom(insertUser());
		long ready = insertRoom(insertUser());
		long guest = insertUser();
		saveChat(blocked, guest, "첫 행사 일정 확인해 주세요");
		saveChat(ready, guest, "둘째 행사 일정 확인해 주세요");
		transactions.executeWithoutResult(status -> {
			jdbc.queryForObject("SELECT pg_advisory_xact_lock(?)", Object.class, blocked);
			// 다른 연결에서 이미 커밋한 후보를 재현합니다. 행사 잠금은 계속 유지합니다.
			var separate = new TransactionTemplate(transactions.getTransactionManager());
			separate.setPropagationBehavior(TransactionTemplate.PROPAGATION_REQUIRES_NEW);
			separate.executeWithoutResult(inner -> jdbc.update("""
				INSERT INTO questions (chat_room_id, chat_message_id, user_id, status, stage)
				SELECT chat_room_id, id, user_id, 'AUTO', 'CANDIDATE'
				FROM chat_messages WHERE chat_room_id IN (?, ?)
				""", blocked, ready));
			await().atMost(WAIT_LIMIT).untilAsserted(() -> {
				assertThat(stages(ready)).containsExactly("GROUPED");
				assertThat(stages(blocked)).containsExactly("CANDIDATE");
			});
		});
		await().atMost(WAIT_LIMIT).untilAsserted(() -> assertThat(stages(blocked)).containsExactly("GROUPED"));
	}

	@Test
	void sharesFourSlotsEvenlyBetweenTwoBusyRooms() {
		long first = insertRoom(insertUser());
		long second = insertRoom(insertUser());
		long participant = insertUser();
		var release = new CountDownLatch(1);
		GMS.pauseChatUntil(release);
		try {
			transactions.executeWithoutResult(status -> {
				registerBurst(first, participant, "첫 행사");
				registerBurst(second, participant, "둘째 행사");
			});
			await().atMost(WAIT_LIMIT).untilAsserted(() -> {
				assertThat(GMS.requests()).hasSize(4);
				assertThat(chatInputs()).filteredOn(text -> text.startsWith("첫 행사")).hasSize(10);
				assertThat(chatInputs()).filteredOn(text -> text.startsWith("둘째 행사")).hasSize(10);
			});
			release.countDown();
			await().atMost(WAIT_LIMIT).untilAsserted(() -> {
				assertThat(stages(first)).hasSize(20).containsOnly("GROUPED");
				assertThat(stages(second)).hasSize(20).containsOnly("GROUPED");
			});
			assertThat(chatInputs()).hasSize(40).doesNotHaveDuplicates();
		} finally {
			release.countDown();
		}
	}

	@Test
	void parallelBatchesYieldToNewRoomAndPlaceOutOfOrderResultsOnceInQuestionOrder() {
		long room = insertRoom(insertUser());
		long other = insertRoom(insertUser());
		long participant = insertUser();
		var releaseEarlier = new CountDownLatch(1);
		var releaseLast = new CountDownLatch(1);
		var releaseNew = new CountDownLatch(1);
		String newcomer = "다른 행사 일정 확인해 주세요";
		String direct = "행사 일정이 어떻게 되나요?";
		GMS.pauseChatUntil(body -> {
			String first = GmsTestServer.chatInputs(body).getFirst().path("text").stringValue();
			if (first.equals(newcomer)) {
				return releaseNew;
			}
			return first.endsWith(" p") ? releaseLast : releaseEarlier;
		});
		try {
			var texts = transactions.execute(status -> registerBurst(room, participant, "행사"));
			await().atMost(WAIT_LIMIT).untilAsserted(() -> {
				assertThat(GMS.requests()).hasSize(4);
				assertThat(chatInputs()).containsExactlyInAnyOrderElementsOf(texts);
				for (var request : GMS.requests()) {
					assertThat(GmsTestServer.chatInputs(request.body())).hasSize(5);
				}
			});

			saveAndPublish(room, participant, 21, direct);
			publish(streamKey(room));
			saveAndPublish(other, participant, 1, newcomer);
			await().atMost(WAIT_LIMIT).untilAsserted(() -> {
				assertThat(stages(room)).hasSize(21).endsWith("PENDING_EMBED");
				assertThat(pendingCount(streamKey(room))).isZero();
				assertThat(stages(other)).containsExactly("CANDIDATE");
			});
			await().atMost(WAIT_LIMIT).during(Duration.ofMillis(600))
				.untilAsserted(() -> assertThat(GMS.requests()).hasSize(4));

			releaseLast.countDown();
			await().atMost(WAIT_LIMIT).untilAsserted(() -> {
				assertThat(GMS.requests()).hasSize(5);
				assertThat(chatInputs().getLast()).isEqualTo(newcomer);
			});
			releaseNew.countDown();
			await().atMost(WAIT_LIMIT).untilAsserted(() -> {
				assertThat(stages(other)).containsExactly("GROUPED");
				assertThat(jdbc.queryForObject("""
					SELECT count(*) FROM questions WHERE chat_room_id = ? AND embedding IS NOT NULL
						AND stage = 'PENDING_EMBED' AND group_id IS NULL AND claim_token IS NULL
					""", Integer.class, room)).isEqualTo(6);
				assertThat(stages(room)).doesNotContain("GROUPED");
			});

			releaseEarlier.countDown();
			await().atMost(WAIT_LIMIT)
				.untilAsserted(() -> assertThat(stages(room)).hasSize(21).containsOnly("GROUPED"));
			assertThat(jdbc.queryForMap("""
				SELECT representative_text, asker_count FROM question_groups WHERE chat_room_id = ?
				""", room)).containsEntry("representative_text", texts.getFirst()).containsEntry("asker_count", 1);
			texts.add(newcomer);
			assertThat(chatInputs()).containsExactlyInAnyOrderElementsOf(texts);
			texts.add(direct);
			var embedded = new ArrayList<String>();
			for (var request : GMS.requests()) {
				if (request.body().has("input")) {
					var inputs = request.body().path("input");
					assertThat(inputs.size()).isBetween(1, 5);
					inputs.forEach(input -> embedded.add(input.stringValue()));
				}
			}
			assertThat(embedded).containsExactlyInAnyOrderElementsOf(texts);
		} finally {
			releaseEarlier.countDown();
			releaseLast.countDown();
			releaseNew.countDown();
			redis.delete(List.of(streamKey(room), streamKey(other)));
		}
	}

	@Test
	void consumesRedisBurstAndRedeliveriesWithoutDuplicatingModelInputs() {
		long room = insertRoom(insertUser());
		long participant = insertUser();
		String stream = streamKey(room);
		var texts = new ArrayList<String>();
		try {
			for (int sequence = 1; sequence <= 50; sequence++) {
				String text = "추가 일정 안내 부탁드립니다 " + (char)('가' + sequence - 1);
				texts.add(text);
				saveAndPublish(room, participant, sequence, text);
				redis.opsForStream().add(stream, Map.of("seq", Integer.toString(sequence)));
			}
			await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
				assertThat(stages(room)).hasSize(50).containsOnly("GROUPED");
				assertThat(pendingCount(stream)).isZero();
			});
			assertThat(chatInputs()).containsExactlyInAnyOrderElementsOf(texts);
			assertThat(jdbc.queryForObject("""
				SELECT count(DISTINCT group_id) FROM questions WHERE chat_room_id = ?
				""", Integer.class, room)).isOne();
		} finally {
			redis.delete(stream);
		}
	}

	@Test
	void resumesStoredVectorsAfterInterruptionWithoutCallingTheModelAgain() {
		long room = insertRoom(insertUser());
		long participant = insertUser();
		transactions.executeWithoutResult(status -> {
			saveChat(room, participant, 1, "첫 행사 일정 확인해 주세요");
			saveChat(room, participant, 2, "다음 행사 일정이 어떻게 되나요?");
			storedChat.register(room, 1);
			storedChat.register(room, 2);
			jdbc.update("""
				UPDATE questions SET next_attempt_at = clock_timestamp() + INTERVAL '1 hour'
				WHERE chat_room_id = ? AND stage = 'CANDIDATE'
				""", room);
			jdbc.update("""
				UPDATE questions SET embedding = array_fill(1::real, ARRAY[1536])::vector,
					embedding_version = content_version, embedding_profile = ?
				WHERE chat_room_id = ? AND stage = 'PENDING_EMBED'
				""", GmsQuestionModels.EMBEDDING_PROFILE, room);
		});
		await().atMost(WAIT_LIMIT)
			.untilAsserted(() -> assertThat(stages(room)).containsExactly("CANDIDATE", "GROUPED"));
		assertThat(GMS.requests()).isEmpty();
	}

	private List<String> registerBurst(long room, long participant, String prefix) {
		var texts = new ArrayList<String>();
		for (int sequence = 1; sequence <= 20; sequence++) {
			String text = prefix + " 일정 확인해 주세요 " + (char)('a' + sequence - 1);
			texts.add(text);
			saveChat(room, participant, sequence, text);
			assertThat(storedChat.register(room, sequence)).isTrue();
		}
		return texts;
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
				new ClassPathResource("db/migration/V4__add_question_group_embeddings.sql"),
				new ClassPathResource("db/migration/V6__add_room_cursor.sql")).execute(source);
			return () -> jdbc.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
		}
	}
}
