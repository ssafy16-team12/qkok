package com.team12.platform.question.classifier;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.connection.RedisStreamCommands.XClaimOptions;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

import com.team12.platform.question.classifier.QuestionChatStreamConsumer.RoomStream;

@ActiveProfiles("classifier")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
	"qkok.classifier.stream.scheduling-enabled=false", "spring.data.redis.database=11"
})
class QuestionChatStreamIntegrationTest {
	private static final String GROUP = QuestionChatStreamConsumer.GROUP;
	private static final String SCHEMA = "question_stream_" + UUID.randomUUID().toString().replace("-", "");
	private static final String OLD_WORKER = "previous-worker";
	private static final Duration ABANDONED_IDLE = Duration.ofSeconds(30);

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private StringRedisTemplate redis;

	@Autowired
	private TransactionTemplate transactions;

	@Autowired
	private QuestionChatStreamConsumer consumer;

	@Autowired
	private StoredChatQuestionService storedChat;

	private long host;
	private long participant;
	private RoomStream room;

	@DynamicPropertySource
	static void databaseSchema(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.hikari.connection-init-sql", () -> "SET search_path TO " + SCHEMA + ", public");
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
			new ClassPathResource("db/migration/V4__add_question_group_embeddings.sql"),
			new ClassPathResource("db/migration/V6__add_room_cursor.sql")).execute(source);
	}

	@AfterAll
	static void dropSchema(
		@Autowired
		JdbcTemplate jdbc) {
		jdbc.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
	}

	@BeforeEach
	void makeRoom() {
		host = insertUser();
		participant = insertUser();
		long roomId = jdbc.queryForObject("""
			INSERT INTO chat_rooms (host_id, title, join_code, status)
			VALUES (?, '테스트 행사', LEFT(?, 20), 'LIVE') RETURNING id
			""", Long.class, host, UUID.randomUUID().toString());
		room = new RoomStream(roomId, "room:{%d}:chat".formatted(roomId));
	}

	@AfterEach
	void deleteStream() {
		redis.delete(room.key());
	}

	@Test
	void retainsAnUncommittedChatThenRegistersAndAcknowledgesAfterCommit() {
		publish("1");
		assertThat(consumer.discoverRooms()).contains(room);

		transactions.executeWithoutResult(status -> {
			saveChat(1, participant, "행사 일정 확인해 주세요");
			consumer.readNew(room);

			assertThat(pendingCount()).isEqualTo(1);
			assertThat(stages()).isEmpty();
		});

		retryOwnPending();

		assertThat(pendingCount()).isZero();
		assertThat(stages()).containsExactly("CANDIDATE");
	}

	@Test
	void registersPersistedTextAndAcknowledgesRepeatedRedisEventsOnlyOncePerChat() {
		saveChat(1, participant, "행사가 몇 시에 끝나나요?");
		publish("1");
		publish("1");

		var scheduler = new QuestionChatStreamScheduler(consumer);
		scheduler.refreshRooms();
		scheduler.readAndCheckPersistence();

		assertThat(pendingCount()).isZero();
		assertThat(stages()).containsExactly("PENDING_EMBED");
	}

	@Test
	void reclaimsAnAbandonedDeliveryWithoutDuplicatingAlreadyCommittedQuestion() {
		saveChat(1, participant, "행사 일정 확인해 주세요");
		RecordId id = publish("1");
		deliverToPreviousWorker(id);
		assertThat(storedChat.register(room.id(), 1)).isTrue();

		consumer.retryPending(room, null, ABANDONED_IDLE, false);

		assertThat(pendingCount()).isEqualTo(1);
		agePending(id, 1);

		consumer.retryPending(room, null, ABANDONED_IDLE, false);

		assertThat(pendingCount()).isZero();
		assertThat(stages()).containsExactly("CANDIDATE");
	}

	@Test
	void retainsAValidSequenceAfterRepeatedDeliveryWhenStorageIsStillDelayed() {
		RecordId id = publish("1");
		deliverToPreviousWorker(id);
		agePending(id, 20);

		consumer.retryPending(room, null, ABANDONED_IDLE, false);

		assertThat(pendingCount()).isEqualTo(1);
		assertThat(stages()).isEmpty();

		saveChat(1, participant, "행사 일정 확인해 주세요");
		retryOwnPending();

		assertThat(pendingCount()).isZero();
		assertThat(stages()).containsExactly("CANDIDATE");
	}

	@Test
	@SuppressWarnings("unchecked") // Spring Data Redis의 StreamOffset 가변 인자
	void advancesRecoveryBeyondAFullPageOfChatsStillWaitingForStorage() {
		List<RecordId> ids = new ArrayList<>();
		for (int sequence = 1; sequence <= 201; sequence++) {
			ids.add(publish(Integer.toString(sequence)));
		}
		saveChat(201, participant, "행사 일정 확인해 주세요");
		var streams = redis.<String, String>opsForStream();
		streams.createGroup(room.key(), ReadOffset.from("0-0"), GROUP);
		streams.read(Consumer.from(GROUP, OLD_WORKER), StreamReadOptions.empty().count(ids.size()),
			StreamOffset.create(room.key(), ReadOffset.lastConsumed()));
		streams.claim(room.key(), GROUP, OLD_WORKER,
			XClaimOptions.minIdle(Duration.ZERO).ids(ids).idle(ABANDONED_IDLE.plusSeconds(1)));

		String next = consumer.retryPending(room, null, ABANDONED_IDLE, false);
		assertThat(next).isEqualTo(ids.get(199).getValue());
		assertThat(pendingCount()).isEqualTo(201);
		assertThat(stages()).isEmpty();

		assertThat(consumer.retryPending(room, next, ABANDONED_IDLE, false)).isNull();
		assertThat(pendingCount()).isEqualTo(200);
		assertThat(stages()).containsExactly("CANDIDATE");
	}

	@Test
	void retainsTheDeliveryOnDatabaseFailureAndAcknowledgesAfterSuccessfulRetry() {
		long chatId = saveChat(1, participant, "행사 일정 확인해 주세요");
		publish("1");
		jdbc.execute("ALTER TABLE questions ADD CONSTRAINT test_fail CHECK (chat_message_id <> " + chatId + ")");
		try {
			consumer.readNew(room);
			assertThat(pendingCount()).isEqualTo(1);
			assertThat(stages()).isEmpty();
		} finally {
			jdbc.execute("ALTER TABLE questions DROP CONSTRAINT test_fail");
		}

		retryOwnPending();

		assertThat(pendingCount()).isZero();
		assertThat(stages()).containsExactly("CANDIDATE");
	}

	@Test
	void acknowledgesIgnoredStoredChatsAndMalformedSequence() {
		saveChat(1, host, "호스트 질문인가요?");
		saveChat(2, participant, "ㅋㅋㅋ");
		publish("1");
		publish("2");
		publish("not-a-sequence");

		consumer.readNew(room);

		assertThat(pendingCount()).isZero();
		assertThat(stages()).isEmpty();
	}

	@Test
	void doesNotRecreateAStreamRemovedAfterDiscovery() {
		publish("1");
		assertThat(consumer.discoverRooms()).contains(room);
		redis.delete(room.key());

		consumer.readNew(room);

		assertThat(redis.hasKey(room.key())).isFalse();
	}

	@SuppressWarnings("unchecked") // Spring Data Redis의 StreamOffset 가변 인자
	private void deliverToPreviousWorker(RecordId id) {
		var streams = redis.<String, String>opsForStream();
		streams.createGroup(room.key(), ReadOffset.from("0-0"), GROUP);
		var deliveries = streams.read(Consumer.from(GROUP, OLD_WORKER),
			StreamOffset.create(room.key(), ReadOffset.lastConsumed()));
		assertThat(deliveries).singleElement().satisfies(delivery -> assertThat(delivery.getId()).isEqualTo(id));
	}

	private void agePending(RecordId id, long deliveries) {
		redis.opsForStream().claim(room.key(), GROUP, OLD_WORKER,
			XClaimOptions.minIdle(Duration.ZERO).ids(id).idle(ABANDONED_IDLE.plusSeconds(1)).retryCount(deliveries));
	}

	private void retryOwnPending() {
		consumer.retryPending(room, null, Duration.ZERO, true);
	}

	private RecordId publish(String sequence) {
		return redis.<String, String>opsForStream().add(room.key(), Map.of("seq", sequence, "text", "Redis 전송 본문"));
	}

	private long pendingCount() {
		return redis.opsForStream().pending(room.key(), GROUP).getTotalPendingMessages();
	}

	private long saveChat(long sequence, long author, String text) {
		return jdbc.queryForObject("""
			INSERT INTO chat_messages (chat_room_id, chat_seq, user_id, content, client_msg_id, received_at)
			VALUES (?, ?, ?, ?, ?, clock_timestamp()) RETURNING id
			""", Long.class, room.id(), sequence, author, text, "message-" + sequence);
	}

	private List<String> stages() {
		return jdbc.queryForList("SELECT stage FROM questions WHERE chat_room_id = ? ORDER BY id",
			String.class, room.id());
	}

	private long insertUser() {
		return jdbc.queryForObject("""
			INSERT INTO users (provider, provider_subject, nickname) VALUES ('google', ?, '참여자') RETURNING id
			""", Long.class, UUID.randomUUID().toString());
	}
}
