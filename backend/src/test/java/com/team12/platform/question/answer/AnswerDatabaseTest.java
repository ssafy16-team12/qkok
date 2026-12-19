package com.team12.platform.question.answer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.team12.platform.common.exception.ApiException;
import com.team12.platform.question.repository.AnswerRepository.Answer;
import com.team12.platform.question.service.MyQuestionService;
import com.team12.platform.question.service.QuestionGroupService;

@ActiveProfiles("api")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = "FLYWAY_ENABLED=false")
class AnswerDatabaseTest {
	private static final String SCHEMA = "answers_" + UUID.randomUUID().toString().replace("-", "");

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private AnswerService answers;

	@Autowired
	private PlatformTransactionManager transactions;

	@Autowired
	private MyQuestionService myQuestions;

	@Autowired
	private QuestionGroupService groups;

	private long host;
	private long room;
	private long group;
	private long asker;
	private int sequence;

	@DynamicPropertySource
	static void configure(DynamicPropertyRegistry registry) {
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
		Flyway.configure().dataSource(source).schemas(SCHEMA).load().migrate();
	}

	@AfterAll
	static void drop(
		@Autowired
		JdbcTemplate jdbc) {
		jdbc.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
	}

	@BeforeEach
	void prepare() {
		host = user();
		asker = user();
		room = event();
		group = createGroup(room);
		ask(room, asker, "AUTO");
	}

	private long createGroup(long eventId) {
		return jdbc.queryForObject("""
			INSERT INTO question_groups (chat_room_id, representative_text)
			VALUES (?, '자료는 어디에 있나요?') RETURNING id
			""", Long.class, eventId);
	}

	@Test
	void notifiesEachEligibleAskerOnceAndOnlyAtStart() {
		ask(room, asker, "HOST_EDITED");
		ask(room, user(), "EXCLUDED");
		ask(event(), user(), "AUTO");
		long deleted = ask(room, user(), "AUTO");
		jdbc.update("UPDATE chat_messages SET deleted_at = now() WHERE id = ?", deleted);
		var first = answers.start(group, host);
		assertThat(first.endedAt()).isNull();
		assertThat(status()).isEqualTo("ANSWERING");
		assertThat(recipients()).containsExactly(asker);
		assertThat(jdbc.queryForObject("""
			SELECT count(*) FROM notifications WHERE event_id = ? AND ref_id = ?
				AND type = 'ANSWER_STARTED' AND push_status = 'PENDING' AND due_at IS NOT NULL
				AND payload = jsonb_build_object('eventId', event_id, 'eventTitle', '테스트 행사',
					'groupId', ref_id, 'representativeText', '자료는 어디에 있나요?')
			""", Integer.class, room, group)).isOne();

		long late = user();
		ask(room, late, "AUTO");
		assertThat(answers.start(group, host)).isEqualTo(first);
		var closed = answers.end(group, host);
		assertThat(closed.startedAt()).isEqualTo(first.startedAt());
		assertThat(closed.endedAt()).isAfterOrEqualTo(first.startedAt());
		assertThat(answers.end(group, host)).isEqualTo(closed);
		assertThat(status()).isEqualTo("ANSWERED");
		assertThat(recipients()).containsExactly(asker);

		reject(() -> answers.start(group, host), HttpStatus.CONFLICT);
		assertThat(answers.end(group, host)).isEqualTo(closed);
		assertThat(recipients()).containsExactly(asker);
	}

	@Test
	void switchingAnswersClosesOnlyThePreviousGroupAndKeepsItsFirstCompletion() {
		long other = createGroup(event());
		var unrelated = answers.start(other, host);
		long first = group;
		var started = answers.start(first, host);
		group = createGroup(room);
		ask(room, asker, "AUTO");
		reject(() -> answers.start(group, asker), HttpStatus.FORBIDDEN);
		assertThat(answers.start(first, host)).isEqualTo(started);
		var second = answers.start(group, host);

		assertThat(status(first)).isEqualTo("ANSWERED");
		assertThat(status()).isEqualTo("ANSWERING");
		assertThat(groups.listForHost(room, host, List.of("ANSWERING"))).singleElement()
			.satisfies(item -> assertThat(item.groupId()).isEqualTo(group));
		var completed = answers.end(first, host);
		assertThat(completed.startedAt()).isEqualTo(started.startedAt());
		assertThat(completed.endedAt()).isEqualTo(second.startedAt());
		reject(() -> answers.start(first, host), HttpStatus.CONFLICT);
		assertThat(answers.end(first, host)).isEqualTo(completed);
		assertThat(answers.start(group, host)).isEqualTo(second);
		assertThat(answers.start(other, host)).isEqualTo(unrelated);
		assertThat(recipients()).containsExactly(asker);
		assertThat(notificationCount()).isEqualTo(2);
	}

	@Test
	void racingDifferentStartsLeaveExactlyOneActiveAnswer() throws Exception {
		long next = createGroup(room);
		var ready = new CountDownLatch(2);
		try (var pool = Executors.newFixedThreadPool(2)) {
			var first = pool.submit(() -> startTogether(ready, group));
			var second = pool.submit(() -> startTogether(ready, next));
			assertThat(first.get(10, TimeUnit.SECONDS).status()).isEqualTo("ANSWERING");
			assertThat(second.get(10, TimeUnit.SECONDS).status()).isEqualTo("ANSWERING");
		}
		assertThat(List.of(status(), status(next))).containsExactlyInAnyOrder("ANSWERED", "ANSWERING");
		assertThat(jdbc.queryForObject("""
			SELECT count(*) FROM question_groups a JOIN question_groups b ON a.chat_room_id = b.chat_room_id
			WHERE a.chat_room_id = ? AND a.status = 'ANSWERED' AND b.status = 'ANSWERING'
				AND a.answered_at = b.answer_started_at
			""", Integer.class, room)).isOne();
	}

	private Answer startTogether(CountDownLatch ready, long id) throws InterruptedException {
		ready.countDown();
		assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
		return answers.start(id, host);
	}

	@Test
	void databaseRejectsASecondActiveAnswer() {
		answers.start(group, host);
		long next = createGroup(room);
		assertThatThrownBy(() -> jdbc.update("UPDATE question_groups SET status = 'ANSWERING' WHERE id = ?", next))
			.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void readsMembershipAfterWaitingForAnInFlightPlacement() throws Exception {
		long joining = user();
		try (var executor = Executors.newSingleThreadExecutor()) {
			var pending = new TransactionTemplate(transactions).execute(tx -> {
				int blocker = jdbc.queryForObject("SELECT pg_backend_pid(), pg_advisory_xact_lock(?)",
					(row, index) -> row.getInt(1), room);
				ask(room, joining, "AUTO");
				var request = executor.submit(() -> answers.start(group, host));
				await().atMost(5, TimeUnit.SECONDS).until(() -> jdbc.queryForObject("""
					SELECT EXISTS (SELECT 1 FROM pg_locks
						WHERE locktype = 'advisory' AND NOT granted AND ? = ANY(pg_blocking_pids(pid)))
					""", Boolean.class, blocker));
				return request;
			});
			assertThat(pending.get(10, TimeUnit.SECONDS).status()).isEqualTo("ANSWERING");
			assertThat(recipients()).containsExactlyInAnyOrder(asker, joining);
		}
	}

	@Test
	void databaseRejectsDuplicateNotificationsForTheSameAskerAndGroup() {
		answers.start(group, host);
		assertThatThrownBy(() -> jdbc.update("""
			INSERT INTO notifications (user_id, event_id, type, ref_id)
			VALUES (?, ?, 'ANSWER_STARTED', ?)
			""", asker, room, group)).isInstanceOf(DataIntegrityViolationException.class);
		assertThat(recipients()).containsExactly(asker);
	}

	@Test
	void hostAndLateAskerReadTheSameAnswerState() {
		answers.start(group, host);
		long late = user();
		jdbc.update("INSERT INTO chat_room_participants (chat_room_id, user_id) VALUES (?, ?)", room, late);
		ask(room, late, "AUTO");

		assertThat(myQuestions.list(room, late)).singleElement().satisfies(item -> {
			assertThat(item.groupId()).isEqualTo(group);
			assertThat(item.groupStatus()).isEqualTo("ANSWERING");
		});
		assertThat(groups.listForHost(room, host, List.of("ANSWERING"))).singleElement().satisfies(item -> {
			assertThat(item.groupId()).isEqualTo(group);
			assertThat(item.questionCount()).isEqualTo(2);
		});

		answers.end(group, host);
		assertThat(myQuestions.list(room, late).getFirst().groupStatus()).isEqualTo("ANSWERED");
		assertThat(groups.listForHost(room, host, List.of("ANSWERING"))).isEmpty();
		assertThat(groups.listForHost(room, host, List.of("ANSWERED"))).hasSize(1);
		assertThat(recipients()).containsExactly(asker);
	}

	@Test
	void simultaneousRequestsKeepTheOriginalTimestamps() throws Exception {
		var started = race(() -> answers.start(group, host));
		assertThat(recipients()).containsExactly(asker);
		assertThat(started.status()).isEqualTo("ANSWERING");
		var ended = race(() -> answers.end(group, host));
		assertThat(ended.startedAt()).isEqualTo(started.startedAt());
		assertThat(ended.endedAt()).isNotNull();
		assertThat(jdbc.queryForObject("""
			SELECT count(*) FROM question_groups WHERE id = ? AND answer_started_at = ? AND answered_at = ?
			""", Integer.class, group, started.startedAt(), ended.endedAt())).isOne();
		assertThat(recipients()).hasSize(1);
	}

	@Test
	void enforcesHostMembershipAndValidStates() {
		reject(() -> answers.start(group, asker), HttpStatus.FORBIDDEN);
		reject(() -> answers.end(group, asker), HttpStatus.FORBIDDEN);
		reject(() -> answers.start(Long.MAX_VALUE, host), HttpStatus.NOT_FOUND);
		reject(() -> answers.end(group, host), HttpStatus.CONFLICT);
		jdbc.update("UPDATE chat_rooms SET status = 'SCHEDULED' WHERE id = ?", room);
		reject(() -> answers.start(group, host), HttpStatus.CONFLICT);
		jdbc.update("UPDATE chat_rooms SET status = 'LIVE' WHERE id = ?", room);
		jdbc.update("UPDATE question_groups SET status = 'EXCLUDED' WHERE id = ?", group);
		reject(() -> answers.start(group, host), HttpStatus.CONFLICT);
		assertThat(recipients()).isEmpty();
	}

	@Test
	void endingAnEventClosesOnlyItsActiveAnswerAndPreservesManualCompletion() {
		long other = createGroup(event());
		var unrelated = answers.start(other, host);
		answers.start(group, host);
		var manual = answers.end(group, host);
		long active = createGroup(room);
		long waiting = createGroup(room);
		var started = answers.start(active, host);
		var ended = endRoom();
		assertThat(status(active)).isEqualTo("ANSWERED");
		assertThat(status(waiting)).isEqualTo("OPEN");
		assertThat(answers.end(active, host)).isEqualTo(new Answer("ANSWERED", started.startedAt(), ended));
		assertThat(answers.end(group, host)).isEqualTo(manual);
		assertThat(answers.start(other, host)).isEqualTo(unrelated);
		reject(() -> answers.start(waiting, host), HttpStatus.CONFLICT);
		jdbc.update("UPDATE chat_rooms SET status = 'ENDED' WHERE id = ?", room);
		assertThat(answers.end(active, host).endedAt()).isEqualTo(ended);
		assertThat(notificationCount()).isOne();
	}

	@Test
	void endingAndRollingBackTheEventAlsoRestoresItsAnswer() {
		var started = answers.start(group, host);
		new TransactionTemplate(transactions).executeWithoutResult(tx -> {
			endRoom();
			assertThat(status()).isEqualTo("ANSWERED");
			tx.setRollbackOnly();
		});
		assertThat(answers.start(group, host)).isEqualTo(started);
		jdbc.update("UPDATE chat_rooms SET status = 'ENDED' WHERE id = ?", room);
		assertThat(status()).isEqualTo("ANSWERED");
		assertThat(answers.end(group, host).endedAt()).isAfterOrEqualTo(started.startedAt());
	}

	@Test
	void startingWhileRoomEndIsCommittingCannotLeaveAnActiveAnswer() throws Exception {
		answers.start(group, host);
		long next = createGroup(room);
		whileBlocked(this::endRoom, () -> {
			reject(() -> answers.start(next, host), HttpStatus.CONFLICT);
			return null;
		});
		assertThat(status()).isEqualTo("ANSWERED");
		assertThat(status(next)).isEqualTo("OPEN");
	}

	@Test
	void eventEndSeesAnAnswerThatCommittedWhileItWaited() throws Exception {
		answers.start(group, host);
		long next = createGroup(room);
		var ended = whileBlocked(() -> answers.start(next, host), this::endRoom);
		assertThat(status()).isEqualTo("ANSWERED");
		assertThat(status(next)).isEqualTo("ANSWERED");
		assertThat(answers.end(next, host).endedAt()).isEqualTo(ended);
	}

	@Test
	void manualCompletionWaitingForTheSwitchKeepsTheNewAnswerActive() throws Exception {
		answers.start(group, host);
		long next = createGroup(room);
		var previous = whileBlocked(() -> answers.start(next, host), () -> answers.end(group, host));
		assertThat(answers.start(next, host).startedAt()).isEqualTo(previous.endedAt());
		assertThat(answers.end(group, host)).isEqualTo(previous);
		assertThat(status(next)).isEqualTo("ANSWERING");
	}

	private <T> T whileBlocked(Runnable first, Callable<T> second) throws Exception {
		try (var executor = Executors.newSingleThreadExecutor()) {
			var pending = new TransactionTemplate(transactions).execute(tx -> {
				int blocker = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
				first.run();
				var request = executor.submit(second);
				await().atMost(5, TimeUnit.SECONDS).until(() -> jdbc.queryForObject("""
					SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid)))
					""", Boolean.class, blocker));
				return request;
			});
			return pending.get(10, TimeUnit.SECONDS);
		}
	}

	private OffsetDateTime endRoom() {
		return jdbc.queryForObject("""
			UPDATE chat_rooms SET status = 'ENDED', ended_at = clock_timestamp() WHERE id = ? RETURNING ended_at
			""", OffsetDateTime.class, room);
	}

	private int notificationCount() {
		return jdbc.queryForObject("SELECT count(*) FROM notifications WHERE event_id = ?", Integer.class, room);
	}

	@Test
	void rollsBackBothGroupsIfNotificationInsertionFails() {
		long previous = createGroup(room);
		var started = answers.start(previous, host);
		jdbc.execute("ALTER TABLE notifications ADD CONSTRAINT reject_insert CHECK (false) NOT VALID");
		try {
			assertThatThrownBy(() -> answers.start(group, host)).isInstanceOf(DataIntegrityViolationException.class);
			assertThat(recipients()).isEmpty();
			assertThat(status()).isEqualTo("OPEN");
			assertThat(answers.start(previous, host)).isEqualTo(started);
			assertThat(jdbc.queryForObject("SELECT answer_started_at FROM question_groups WHERE id = ?",
				OffsetDateTime.class, group)).isNull();
		} finally {
			jdbc.execute("ALTER TABLE notifications DROP CONSTRAINT reject_insert");
		}
		answers.start(group, host);
		assertThat(recipients()).containsExactly(asker);
	}

	private Answer race(Supplier<Answer> request) throws Exception {
		var ready = new CountDownLatch(2);
		try (var pool = Executors.newFixedThreadPool(2)) {
			Callable<Answer> action = () -> {
				ready.countDown();
				assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
				return request.get();
			};
			var first = pool.submit(action);
			var second = pool.submit(action);
			var result = first.get(10, TimeUnit.SECONDS);
			assertThat(second.get(10, TimeUnit.SECONDS)).isEqualTo(result);
			return result;
		}
	}

	private void reject(Runnable request, HttpStatus status) {
		assertThatThrownBy(request::run).isInstanceOfSatisfying(ApiException.class,
			error -> assertThat(error.status()).isEqualTo(status));
	}

	private List<Long> recipients() {
		return jdbc.queryForList("""
			SELECT user_id FROM notifications WHERE type = 'ANSWER_STARTED' AND event_id = ? AND ref_id = ?
			""", Long.class, room, group);
	}

	private String status() {
		return status(group);
	}

	private String status(long id) {
		return jdbc.queryForObject("SELECT status FROM question_groups WHERE id = ?", String.class, id);
	}

	private long user() {
		return jdbc.queryForObject("""
			INSERT INTO users (provider, provider_subject, nickname) VALUES ('google', ?, '사용자') RETURNING id
			""", Long.class, UUID.randomUUID().toString());
	}

	private long event() {
		return jdbc.queryForObject("""
			INSERT INTO chat_rooms (host_id, title, join_code, status) VALUES (?, '테스트 행사', ?, 'LIVE') RETURNING id
			""", Long.class, host, UUID.randomUUID().toString().substring(0, 12));
	}

	private long ask(long event, long user, String status) {
		int seq = ++sequence;
		long message = jdbc.queryForObject("""
			INSERT INTO chat_messages (chat_room_id, chat_seq, user_id, content, client_msg_id, received_at)
			VALUES (?, ?, ?, '질문 내용', ?, now()) RETURNING id
			""", Long.class, event, seq, user, "answer-" + seq);
		jdbc.update("""
			INSERT INTO questions (chat_room_id, chat_message_id, group_id, user_id, status, stage)
			VALUES (?, ?, ?, ?, ?, 'GROUPED')
			""", event, message, group, user, status);
		return message;
	}
}
