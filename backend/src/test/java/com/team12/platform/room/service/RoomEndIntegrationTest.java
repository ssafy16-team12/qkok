package com.team12.platform.room.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.team12.platform.chat.lua.ChatKeys;
import com.team12.platform.common.exception.ApiException;
import com.team12.platform.question.answer.AnswerService;

@ActiveProfiles("api")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = "FLYWAY_ENABLED=false")
class RoomEndIntegrationTest {
	private static final String SCHEMA = "room_end_" + UUID.randomUUID().toString().replace("-", "");

	@Autowired
	private RoomEndService rooms;

	@Autowired
	private AnswerService answers;

	@Autowired
	private RoomCreationService creation;

	@Autowired
	private RoomStartService starts;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private PlatformTransactionManager transactions;

	@Autowired
	private StringRedisTemplate redis;

	private long host;
	private long room;

	@DynamicPropertySource
	static void configure(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.hikari.schema", () -> SCHEMA);
	}

	@BeforeAll
	static void migrate(
		@Autowired
		JdbcTemplate jdbc,
		@Autowired
		DataSource source) {
		jdbc.execute("CREATE SCHEMA " + SCHEMA);
		new ResourceDatabasePopulator(new ClassPathResource("db/migration/V2__create_core_schema.sql"),
			new ClassPathResource("db/migration/V3__add_question_classification_claims.sql"),
			new ClassPathResource("db/migration/V7__add_answer_notifications.sql")).execute(source);
		var triggers = new ResourceDatabasePopulator(
			new ClassPathResource("db/migration/V8__finish_active_answers.sql"));
		triggers.setSeparator(ScriptUtils.EOF_STATEMENT_SEPARATOR);
		triggers.execute(source);
		new ResourceDatabasePopulator(
			new ClassPathResource("db/migration/V9__add_room_end_stream_id.sql"),
			new ClassPathResource("db/migration/V17__add_user_withdrawal.sql")).execute(source);
		// 다른 통합 테스트의 Redis 행사 키와 겹치지 않게 한다.
		jdbc.execute("ALTER TABLE chat_rooms ALTER COLUMN id RESTART WITH "
			+ ThreadLocalRandom.current().nextLong(100_000_000_000L, 900_000_000_000L));
	}

	@AfterAll
	static void drop(
		@Autowired
		JdbcTemplate jdbc) {
		jdbc.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
	}

	@BeforeEach
	void prepare() {
		host = jdbc.queryForObject("""
			INSERT INTO users(provider, provider_subject, nickname) VALUES ('google', ?, '호스트') RETURNING id
			""", Long.class, UUID.randomUUID().toString());
		room = creation.create(host, "행사").id();
		starts.start(room, host);
	}

	@AfterEach
	void clean() {
		redis.delete(List.of(ChatKeys.ended(room), ChatKeys.seq(room), ChatKeys.chat(room)));
	}

	@Test
	void completesOnlyTheActiveAnswerAtTheFirstRoomEndTime() {
		long manual = startAnswer();
		var completed = answers.end(manual, host);
		long active = startAnswer();

		var ended = rooms.end(room, host);
		assertCompletedAt(active, ended.endedAt());
		assertThat(rooms.end(room, host)).isEqualTo(ended);
		assertThat(answers.end(active, host).endedAt()).isEqualTo(ended.endedAt());
		assertThat(answers.end(manual, host)).isEqualTo(completed);
	}

	@Test
	void rejectsInvalidRequestsBeforeBlockingChat() {
		reject(room, host + 1, HttpStatus.FORBIDDEN);
		reject(Long.MAX_VALUE, host, HttpStatus.NOT_FOUND);
		jdbc.update("UPDATE chat_rooms SET status = 'SCHEDULED' WHERE id = ?", room);
		reject(room, host, HttpStatus.CONFLICT);
		assertThat(redis.hasKey(ChatKeys.ended(room))).isFalse();
		assertThat(boundary()).isNull();
	}

	@Test
	void simultaneousClosuresKeepTheFirstTimeEvenWithoutAStream() throws Exception {
		var ready = new CountDownLatch(2);
		try (var pool = Executors.newFixedThreadPool(2)) {
			var first = pool.submit(() -> closeTogether(ready));
			var second = pool.submit(() -> closeTogether(ready));
			var result = first.get(10, TimeUnit.SECONDS);
			assertThat(second.get(10, TimeUnit.SECONDS)).isEqualTo(result);
			assertThat(result.endedAt()).isNotNull();
			assertThat(result.status()).isEqualTo("ENDED");
			assertThat(rooms.end(room, host)).isEqualTo(result);
		}
		reject(room, host + 1, HttpStatus.FORBIDDEN);
		assertThat(boundary()).isEqualTo("0-0");
		assertThat(accept()).isEqualTo("ENDED");
		assertThat(redis.hasKey(ChatKeys.seq(room))).isFalse();
		assertThat(redis.hasKey(ChatKeys.chat(room))).isFalse();
	}

	private RoomEndService.EndedRoom closeTogether(CountDownLatch ready) throws InterruptedException {
		ready.countDown();
		assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
		return rooms.end(room, host);
	}

	@Test
	void concurrentChatIsEitherIncludedOrRejectedAndNeverDeleted() throws Exception {
		assertThat(accept()).isEqualTo("OK");
		var ready = new CountDownLatch(2);
		try (var pool = Executors.newFixedThreadPool(2)) {
			var close = pool.submit(() -> closeTogether(ready));
			ready.countDown();
			assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
			String result = accept();
			close.get(10, TimeUnit.SECONDS);
			assertThat(result).isIn("OK", "ENDED");
			assertThat(accept()).isEqualTo("ENDED");
			var messages = redis.opsForStream().range(ChatKeys.chat(room), Range.unbounded());
			assertThat(messages).hasSize("OK".equals(result) ? 2 : 1);
			assertThat(boundary()).isEqualTo(messages.getLast().getId().getValue());
			assertThat(redis.opsForValue().get(ChatKeys.seq(room))).isEqualTo(String.valueOf(messages.size()));
		}
	}

	@Test
	void keepsLastGeneratedIdWhenEveryRecordWasTrimmed() {
		assertThat(accept()).isEqualTo("OK");
		var last = redis.opsForStream().range(ChatKeys.chat(room), Range.unbounded()).getLast().getId();
		redis.opsForStream().trim(ChatKeys.chat(room), 0);
		assertThat(redis.opsForStream().size(ChatKeys.chat(room))).isZero();
		rooms.end(room, host);
		assertThat(boundary()).isEqualTo(last.getValue());
	}

	@Test
	void redisErrorLeavesTheRoomAndGiveawayLive() {
		long prize = giveaway(room, "RANDOM", "OPEN");
		redis.opsForValue().set(ChatKeys.chat(room), "wrong-type");
		reject(room, host, HttpStatus.SERVICE_UNAVAILABLE);
		assertThat(redis.hasKey(ChatKeys.ended(room))).isFalse();
		assertThat(boundary()).isNull();
		assertThat(roomStatus()).isEqualTo("LIVE");
		assertThat(status(prize)).isEqualTo("OPEN");
	}

	@Test
	void databaseFailureKeepsChatClosedAndRetryFinishesAtTheSameBoundary() {
		long active = startAnswer();
		assertThat(accept()).isEqualTo("OK");
		var last = redis.opsForStream().range(ChatKeys.chat(room), Range.unbounded()).getLast().getId();
		long prize = giveaway(room, "RANDOM", "OPEN");
		jdbc.execute("ALTER TABLE giveaways ADD CONSTRAINT fail_close CHECK (status <> 'CANCELLED') NOT VALID");
		try {
			assertThatThrownBy(() -> rooms.end(room, host)).isInstanceOf(DataIntegrityViolationException.class);
			assertThat(roomStatus()).isEqualTo("LIVE");
			assertThat(jdbc.queryForObject("""
				SELECT status = 'ANSWERING' AND answered_at IS NULL FROM question_groups WHERE id = ?
				""", Boolean.class, active)).isTrue();
			assertThat(boundary()).isNull();
			assertThat(status(prize)).isEqualTo("OPEN");
			assertThat(accept()).isEqualTo("ENDED");
			assertThat(redis.getExpire(ChatKeys.ended(room))).isEqualTo(-1);
		} finally {
			jdbc.execute("ALTER TABLE giveaways DROP CONSTRAINT fail_close");
		}
		var result = rooms.end(room, host);
		assertCompletedAt(active, result.endedAt());
		assertThat(boundary()).isEqualTo(last.getValue());
		assertThat(status(prize)).isEqualTo("CANCELLED");
		redis.delete(ChatKeys.chat(room));
		assertThat(rooms.end(room, host)).isEqualTo(result);
		assertThat(boundary()).isEqualTo(last.getValue());
	}

	private long startAnswer() {
		long group = jdbc.queryForObject("""
			INSERT INTO question_groups (chat_room_id, representative_text) VALUES (?, '질문') RETURNING id
			""", Long.class, room);
		assertThat(answers.start(group, host).status()).isEqualTo("ANSWERING");
		return group;
	}

	private void assertCompletedAt(long group, OffsetDateTime endedAt) {
		assertThat(jdbc.queryForObject("""
			SELECT status = 'ANSWERED' AND answered_at = ? FROM question_groups WHERE id = ?
			""", Boolean.class, endedAt, group)).isTrue();
	}

	private String accept() {
		var script = RedisScript.of(new ClassPathResource("lua/accept_chat.lua"), List.class);
		var keys = List.of(ChatKeys.seq(room), ChatKeys.chat(room), ChatKeys.ended(room));
		return redis.execute(script, keys, "42", "질문자", "질문", UUID.randomUUID().toString()).getFirst().toString();
	}

	private String roomStatus() {
		return jdbc.queryForObject("SELECT status FROM chat_rooms WHERE id = ?", String.class, room);
	}

	private String boundary() {
		return jdbc.queryForObject("SELECT end_stream_id FROM chat_rooms WHERE id = ?", String.class, room);
	}

	private void reject(long roomId, long userId, HttpStatus status) {
		assertThatThrownBy(() -> rooms.end(roomId, userId)).isInstanceOfSatisfying(ApiException.class,
			error -> assertThat(error.status()).isEqualTo(status));
	}

	@Test
	void cancelsOnlyActivePrizesAndPreservesCommittedResults() {
		long other = creation.create(host, "다른 행사").id();
		starts.start(other, host);
		long unrelated = giveaway(other, "FIRST_COME", "SCHEDULED");
		long scheduled = giveaway(room, "RANDOM", "SCHEDULED");
		long active = giveaway(room, "FIRST_COME", "OPEN");
		long closed = giveaway(room, "RANDOM", "CLOSED");
		long drawn = giveaway(room, "RANDOM", "DRAWN");
		jdbc.update("UPDATE giveaways SET cutoff_seq = 11 WHERE id = ?", closed);
		jdbc.update("UPDATE giveaways SET winner_count = 1 WHERE id = ?", active);
		long participant = jdbc.queryForObject("""
			INSERT INTO users(provider, provider_subject, nickname) VALUES ('google', ?, '참여자') RETURNING id
			""", Long.class, UUID.randomUUID().toString());
		long winner = jdbc.queryForObject("""
			INSERT INTO giveaway_winners(giveaway_id, user_id, win_rank, status)
			VALUES (?, ?, 1, 'ASSIGNED') RETURNING id
			""", Long.class, active, participant);
		jdbc.update("""
			INSERT INTO coupons(giveaway_id, winner_id, code, status, assigned_at)
			VALUES (?, ?, ?, 'ASSIGNED', now())
			""", active, winner, UUID.randomUUID().toString());
		jdbc.update("INSERT INTO notifications(user_id, event_id, type, ref_id) VALUES (?, ?, 'WON', ?)",
			participant, room, winner);

		var end = rooms.end(room, host);
		assertThat(status(scheduled)).isEqualTo("CANCELLED");
		assertThat(status(active)).isEqualTo("CANCELLED");
		assertThat(status(unrelated)).isEqualTo("SCHEDULED");
		assertThat(status(closed)).isEqualTo("CLOSED");
		assertThat(status(drawn)).isEqualTo("DRAWN");
		assertThat(jdbc.queryForObject("SELECT cutoff_seq FROM giveaways WHERE id = ?", Long.class, closed))
			.isEqualTo(11);
		assertThat(jdbc.queryForObject("SELECT ended_at FROM giveaways WHERE id = ?", OffsetDateTime.class, active))
			.isEqualTo(end.endedAt());
		assertThat(jdbc.queryForObject("""
			SELECT count(*) FROM giveaway_winners w JOIN coupons c ON c.winner_id = w.id
			JOIN notifications n ON n.ref_id = w.id AND n.type = 'WON'
			WHERE w.id = ? AND w.status = 'ASSIGNED' AND c.status = 'ASSIGNED'
			""", Integer.class, winner)).isOne();
	}

	@Test
	void pendingClosureRechecksStatusAfterAConcurrentDrawCutoff() throws Exception {
		long prize = giveaway(room, "RANDOM", "OPEN");
		try (var pool = Executors.newSingleThreadExecutor()) {
			var pending = new TransactionTemplate(transactions).execute(tx -> {
				int blocker = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
				jdbc.update("UPDATE giveaways SET status = 'CLOSED', cutoff_seq = 7 WHERE id = ?", prize);
				var end = pool.submit(() -> rooms.end(room, host));
				awaitBlockedBy(blocker);
				return end;
			});
			assertThat(pending.get(10, TimeUnit.SECONDS).status()).isEqualTo("ENDED");
		}
		assertThat(status(prize)).isEqualTo("CLOSED");
	}

	@Test
	void selectionWaitingForClosureCannotDecideANewWinner() throws Exception {
		long prize = giveaway(room, "FIRST_COME", "OPEN");
		try (var pool = Executors.newSingleThreadExecutor()) {
			var pending = new TransactionTemplate(transactions).execute(tx -> {
				int blocker = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
				rooms.end(room, host);
				var decision = pool.submit(() -> jdbc.update("""
					UPDATE giveaways SET winner_count = winner_count + 1
					WHERE id = ? AND status = 'OPEN'
					""", prize));
				awaitBlockedBy(blocker);
				return decision;
			});
			assertThat(pending.get(10, TimeUnit.SECONDS)).isZero();
		}
		assertThat(status(prize)).isEqualTo("CANCELLED");
	}

	private void awaitBlockedBy(int blocker) {
		await().atMost(5, TimeUnit.SECONDS).until(() -> jdbc.queryForObject("""
			SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid)))
			""", Boolean.class, blocker));
	}

	private long giveaway(long eventId, String type, String state) {
		return jdbc.queryForObject("""
			INSERT INTO giveaways(chat_room_id, type, prize_name, capacity, status, opens_at)
			VALUES (?, ?, '경품', 2, ?, CASE WHEN ? = 'FIRST_COME' AND ? = 'OPEN' THEN now() END) RETURNING id
			""", Long.class, eventId, type, state, type, state);
	}

	private String status(long prize) {
		return jdbc.queryForObject("SELECT status FROM giveaways WHERE id = ?", String.class, prize);
	}
}
