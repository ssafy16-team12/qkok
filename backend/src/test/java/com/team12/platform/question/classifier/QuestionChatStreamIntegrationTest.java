package com.team12.platform.question.classifier;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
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

import com.team12.platform.PlatformApplication;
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
		long roomId = insertRoom();
		room = new RoomStream(roomId, "room:{%d}:chat".formatted(roomId));
	}

	private long insertRoom() {
		return jdbc.queryForObject("""
			INSERT INTO chat_rooms (host_id, title, join_code, status)
			VALUES (?, '테스트 행사', LEFT(?, 20), 'LIVE') RETURNING id
			""", Long.class, host, UUID.randomUUID().toString());
	}

	@AfterEach
	void deleteStream() {
		redis.delete(room.key());
	}

	@Test
	void recoversOnlyMissingCandidatesFromTheRequestedRoomAndInclusiveRange() {
		saveChat(1, participant, "범위 이전인가요?");
		long first = saveChat(2, participant, "언제 시작하나요?");
		saveChat(3, host, "호스트 질문인가요?");
		saveChat(4, participant, "ㅋㅋㅋ");
		long removed = saveChat(5, participant, "삭제된 질문인가요?");
		jdbc.update("UPDATE chat_messages SET deleted_at = now() WHERE id = ?", removed);
		long existing = saveChat(6, participant, "기존 질문인가요?");
		storedChat.register(room.id(), 6);
		jdbc.update("UPDATE questions SET stage = 'REJECTED', attempts = 2 WHERE chat_message_id = ?", existing);
		long last = saveChat(9, participant, "행사 일정 확인해 주세요");
		saveChat(10, participant, "범위 이후인가요?");
		long otherRoom = insertRoom();
		long otherChat = saveChat(otherRoom, 2, participant, "다른 행사의 질문인가요?");

		publish("2");
		publish("9");
		assertThat(redis.delete(room.key())).isTrue();

		var page = storedChat.recoverPage(room.id(), 2, 9);

		assertThat(page.scanned()).isEqualTo(6);
		assertThat(page.inserted()).isEqualTo(2);
		assertThat(page.lastSeq()).isEqualTo(9);
		assertThat(storedChat.recoverPage(room.id(), 2, 9).inserted()).isZero();
		assertThat(jdbc.queryForList("SELECT chat_message_id FROM questions WHERE chat_room_id = ? ORDER BY id",
			Long.class, room.id()))
			.containsExactly(existing, first, last);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM questions WHERE chat_message_id = ?",
			Integer.class, otherChat)).isZero();
		assertThat(stages()).containsExactly("REJECTED", "PENDING_EMBED", "CANDIDATE");
		assertThat(jdbc.queryForObject("SELECT attempts FROM questions WHERE chat_message_id = ?", Integer.class,
			existing)).isEqualTo(2);
		assertThat(redis.hasKey(room.key())).isFalse();
	}

	@Test
	void doesNotResetCompletedGroupsOrTreatMissingRowsAsCandidates() {
		long chatId = saveChat(12, participant, "답변이 끝났나요?");
		long groupId = jdbc.queryForObject("""
			INSERT INTO question_groups (chat_room_id, representative_text, asker_count, status, answered_at)
			VALUES (?, '대표 질문', 1, 'ANSWERED', now()) RETURNING id
			""", Long.class, room.id());
		jdbc.update("""
			INSERT INTO questions (chat_room_id, chat_message_id, user_id, group_id, status, stage, source)
			VALUES (?, ?, ?, ?, 'AUTO', 'GROUPED', 'LLM')
			""", room.id(), chatId, participant, groupId);

		assertThat(storedChat.recoverPage(room.id(), 1, 11).scanned()).isZero();
		assertThat(storedChat.recoverPage(room.id(), 12, 12).inserted()).isZero();

		assertThat(jdbc.queryForObject("""
			SELECT count(*) FROM questions q JOIN question_groups g ON g.id = q.group_id
			WHERE q.chat_message_id = ? AND q.stage = 'GROUPED' AND q.source = 'LLM'
				AND g.id = ? AND g.status = 'ANSWERED' AND g.asker_count = 1
			""", Integer.class, chatId, groupId)).isEqualTo(1);
	}

	@Test
	void recoversMultiplePagesThroughTheIsolatedCommandWithoutAcknowledgingTheStream() {
		jdbc.update("""
			INSERT INTO chat_messages (chat_room_id, chat_seq, user_id, content, client_msg_id, received_at)
			SELECT ?, n * 2, ?, '시작 시간은 언제인가요?', 'test-' || n, now() FROM generate_series(1, 202) n
			""", room.id(), participant);
		deliverToPreviousWorker(publish("2"));

		try (var recovery = new SpringApplicationBuilder(PlatformApplication.class)
			.profiles("question-recovery")
			.run("--spring.main.web-application-type=none",
				"--spring.datasource.hikari.connection-init-sql=SET search_path TO " + SCHEMA + ", public",
				"--room-id=" + room.id(), "--from-seq=2", "--to-seq=402")) {
			assertThat(recovery.containsBean("questionRecoveryRunner")).isTrue();
			assertThat(recovery.containsBean("questionChatStreamScheduler")).isFalse();
			assertThat(recovery.containsBean("questionModelScheduler")).isFalse();
			assertThat(recovery.getBeansOfType(QuestionChatStreamConsumer.class)).isEmpty();
		}
		assertThat(stages()).hasSize(201).containsOnly("PENDING_EMBED");
		assertThat(pendingCount()).isEqualTo(1);
		assertThat(redis.opsForStream().size(room.key())).isEqualTo(1);
		assertThat(storedChat.recoverPage(room.id(), 402, 402).inserted()).isZero();
		assertThat(storedChat.recoverPage(room.id(), 404, 404).inserted()).isEqualTo(1);
	}

	@Test
	void liveRedisDeliveryAndConcurrentRecoveryInsertOnlyOnce() throws Exception {
		saveChat(7, participant, "행사 종료는 몇 시인가요?");
		publish("7");
		var start = new CyclicBarrier(3);
		try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
			var live = executor.submit(() -> {
				start.await(5, TimeUnit.SECONDS);
				consumer.readNew(room);
				return pendingCount();
			});
			var first = executor.submit(() -> {
				start.await(5, TimeUnit.SECONDS);
				return storedChat.recoverPage(room.id(), 7, 7).inserted();
			});
			var second = executor.submit(() -> {
				start.await(5, TimeUnit.SECONDS);
				return storedChat.recoverPage(room.id(), 7, 7).inserted();
			});
			assertThat(live.get(10, TimeUnit.SECONDS)).isZero();
			assertThat(first.get(10, TimeUnit.SECONDS) + second.get(10, TimeUnit.SECONDS)).isBetween(0, 1);
		}
		assertThat(stages()).containsExactly("PENDING_EMBED");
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
	void onlyProcessesDeliveredSequencesAndRetriesMissingOnesSeparately() {
		saveChat(1, participant, "시작 시각은 언제인가요?");
		saveChat(2, participant, "전달되지 않은 질문인가요?");
		publish("1");
		publish("3");
		publish("1");
		consumer.readNew(room);

		assertThat(stages()).containsExactly("PENDING_EMBED");
		assertThat(pendingCount()).isOne();
		saveChat(3, participant, "행사 일정 확인해 주세요");
		retryOwnPending();

		assertThat(stages()).containsExactly("PENDING_EMBED", "CANDIDATE");
		assertThat(pendingCount()).isZero();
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
		saveChat(2, participant, "종료 시각은 언제인가요?");
		publish("2");
		jdbc.execute("ALTER TABLE questions ADD CONSTRAINT test_fail CHECK (chat_message_id <> " + chatId + ")");
		try {
			consumer.readNew(room);
			assertThat(pendingCount()).isEqualTo(1);
			assertThat(stages()).containsExactly("PENDING_EMBED");
		} finally {
			jdbc.execute("ALTER TABLE questions DROP CONSTRAINT test_fail");
		}

		retryOwnPending();

		assertThat(pendingCount()).isZero();
		assertThat(stages()).containsExactly("PENDING_EMBED", "CANDIDATE");
	}

	@Test
	void acknowledgesRepeatedEntriesWithoutHidingRequestsOrRecreatingNoiseDuringRecovery() {
		var texts = List.of("받고 싶어요", "응모합니다", "응모합니다", "오늘 발표 기대돼요", "소리 잘 들려요",
			"기억이 나요", "와 신나요", "저요?", "응모합니다?", "뭐지?", "ㅁㄴㅇ치ㅏㅢㅏ므치ㅏ므치마느ㅏ밍ㅁㄴ?",
			"다들 점심 드셨나요?", "저도 응모할 수 있나요?", "발표 자료 받고 싶어요",
			"행사 끝났나요", "당첨자가 정해졌나요", "다들 화면이 안 보이는데 화면 공유 켜져 있나요?",
			"마이크 켜져 있어요? 감사합니다", "마이크 켜져 있나요? ㅠㅠ", "주차 가능?", "발표 자료 공유 가능?",
			"화면을 크게 해주시면 좋겠습니다", "음량 좀 올려주시면 감사하겠습니다", "발표 자료 공유해 주시기 바랍니다");
		for (int index = 0; index < texts.size(); index++) {
			saveChat(index + 1, participant, texts.get(index));
			publish(Integer.toString(index + 1));
		}

		consumer.readNew(room);

		assertThat(pendingCount()).isZero();
		var registered = stages();
		assertThat(registered).startsWith("PENDING_EMBED").hasSize(12);
		assertThat(registered.subList(1, registered.size())).containsOnly("CANDIDATE");
		var page = storedChat.recoverPage(room.id(), 1, texts.size());
		assertThat(page.scanned()).isEqualTo(texts.size());
		assertThat(page.inserted()).isZero();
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
		return saveChat(room.id(), sequence, author, text);
	}

	private long saveChat(long roomId, long sequence, long author, String text) {
		return jdbc.queryForObject("""
			INSERT INTO chat_messages (chat_room_id, chat_seq, user_id, content, client_msg_id, received_at)
			VALUES (?, ?, ?, ?, ?, clock_timestamp()) RETURNING id
			""", Long.class, roomId, sequence, author, text, "message-" + sequence);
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
