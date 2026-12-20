package com.team12.platform.question.classifier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import com.team12.platform.chat.lua.ChatKeys;
import com.team12.platform.persist.ChatBatchPersister;
import com.team12.platform.persist.ChatBatchPersister.BatchResult;
import com.team12.platform.persist.ChatPersistProgress;
import com.team12.platform.question.classifier.QuestionChatStreamConsumer.RoomStream;

/**
 * Persister와 질문 분류기를 같은 Worker에서 함께 돌릴 때, 같은 clientMsgId 재전송이 새 순번으로 들어와도
 * 분류기 대기열에 남지 않는지 확인한다. 재전송 채팅은 저장되지 않으므로 순번으로 행을 찾을 수 없다.
 */
@ActiveProfiles({"persister", "classifier"})
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
	"spring.flyway.enabled=true", "spring.data.redis.database=14", "qkok.persister.enabled=false",
	"qkok.classifier.stream.scheduling-enabled=false", "spring.datasource.hikari.maximum-pool-size=4"
})
class PersistedResendClassificationIntegrationTest {
	@Autowired
	private ChatBatchPersister persister;

	@Autowired
	private QuestionChatStreamConsumer consumer;

	@Autowired
	private StoredChatQuestionService storedChats;

	@MockitoSpyBean
	private ChatPersistProgress progress;

	@Autowired
	private JdbcTemplate database;

	@Autowired
	private StringRedisTemplate redis;

	private final RedisScript<List> accept = RedisScript.of(new ClassPathResource("lua/accept_chat.lua"), List.class);
	private long hostId;
	private long userId;
	private long roomId;
	private RoomStream room;

	@BeforeEach
	void setUp() {
		hostId = insertUser("host");
		userId = insertUser("participant");
		roomId = database.queryForObject("""
			INSERT INTO chat_rooms (host_id, title, join_code, status) VALUES (?, '행사', ?, 'LIVE') RETURNING id
			""", Long.class, hostId, "R" + System.nanoTime());
		room = new RoomStream(roomId, ChatKeys.chat(roomId));
		database.update("INSERT INTO room_cursor (chat_room_id) VALUES (?)", roomId);
	}

	@AfterEach
	void cleanUp() {
		redis.delete(List.of(ChatKeys.chat(roomId), ChatKeys.seq(roomId), ChatKeys.ended(roomId)));
		database.update("DELETE FROM questions WHERE chat_room_id = ?", roomId);
		database.update("DELETE FROM chat_messages WHERE chat_room_id = ?", roomId);
		database.update("DELETE FROM room_cursor WHERE chat_room_id = ?", roomId);
		database.update("DELETE FROM chat_rooms WHERE id = ?", roomId);
		database.update("DELETE FROM users WHERE id IN (?, ?)", hostId, userId);
	}

	@Test
	void acknowledgesResentChatThatPersisterSkipped() {
		String clientMsgId = UUID.randomUUID().toString();
		accept(clientMsgId, "발표 자료는 어디서 받나요?");
		accept(clientMsgId, "발표 자료는 어디서 받나요?");

		// 저장 전에는 두 레코드 모두 "아직 저장 안 됨"이라 대기열에 남는다.
		consumer.readNew(room);
		assertThat(pendingCount()).isEqualTo(2);

		assertThat(persister.persistNext(roomId)).isEqualTo(BatchResult.PERSISTED);
		consumer.retryPending(room, null, Duration.ZERO, true);

		assertThat(pendingCount()).isZero();
		assertThat(database.queryForObject("SELECT count(*) FROM chat_messages WHERE chat_room_id = ?",
			Integer.class, roomId)).isEqualTo(1);
		assertThat(database.queryForObject("SELECT count(*) FROM questions WHERE chat_room_id = ?",
			Integer.class, roomId)).isEqualTo(1);
	}

	@Test
	void classifiesChatCommittedBetweenTheProgressCheckAndTheRowLookup() throws Exception {
		accept(UUID.randomUUID().toString(), "질문 있어요?");
		// 커서를 읽고 행을 조회하기 전에 다른 워커가 저장을 커밋한다.
		try (var otherWorker = Executors.newSingleThreadExecutor()) {
			doAnswer(call -> {
				Object before = call.callRealMethod();
				assertThat(otherWorker.submit(() -> persister.persistNext(roomId)).get(10, TimeUnit.SECONDS))
					.isEqualTo(BatchResult.PERSISTED);
				return before;
			}).when(progress).lastPersistedSequence(roomId);

			assertThat(storedChats.register(roomId, 1)).isTrue();
		}

		assertThat(database.queryForObject("SELECT count(*) FROM questions WHERE chat_room_id = ?",
			Integer.class, roomId)).isEqualTo(1);
	}

	private void accept(String clientMsgId, String text) {
		List<?> result = redis.execute(accept, List.of(ChatKeys.seq(roomId), ChatKeys.chat(roomId),
			ChatKeys.ended(roomId)), Long.toString(userId), "참여자", text, clientMsgId);
		assertThat(result).first().isEqualTo("OK");
	}

	private long pendingCount() {
		return redis.opsForStream().pending(room.key(), QuestionChatStreamConsumer.GROUP).getTotalPendingMessages();
	}

	private long insertUser(String name) {
		return database.queryForObject("""
			INSERT INTO users (provider, provider_subject, nickname) VALUES ('google', ?, ?) RETURNING id
			""", Long.class, name + "-" + System.nanoTime(), name);
	}
}
