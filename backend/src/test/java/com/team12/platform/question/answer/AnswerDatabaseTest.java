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

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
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
		new ResourceDatabasePopulator(
			new ClassPathResource("db/migration/V2__create_core_schema.sql"),
			new ClassPathResource("db/migration/V3__add_question_classification_claims.sql"),
			new ClassPathResource("db/migration/V4__add_question_group_embeddings.sql"),
			new ClassPathResource("db/migration/V7__add_answer_notifications.sql")).execute(source);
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
		group = createGroup();
		ask(room, asker, "AUTO");
	}

	private long createGroup() {
		return jdbc.queryForObject("""
			INSERT INTO question_groups (chat_room_id, representative_text)
			VALUES (?, '자료는 어디에 있나요?') RETURNING id
			""", Long.class, room);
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
	void anotherGroupStartsIndependentlyAndLateCompletionOnlyAffectsItsOwnGroup() {
		long first = group;
		var started = answers.start(first, host);
		group = createGroup();
		ask(room, asker, "AUTO");
		var second = answers.start(group, host);
		assertThat(answers.start(first, host)).isEqualTo(started);
		assertThat(groups.listForHost(room, host, List.of("ANSWERING"))).hasSize(2);

		var completed = answers.end(first, host);
		reject(() -> answers.start(first, host), HttpStatus.CONFLICT);
		assertThat(answers.end(first, host)).isEqualTo(completed);
		assertThat(answers.start(group, host)).isEqualTo(second);
		assertThat(status()).isEqualTo("ANSWERING");
		assertThat(recipients()).containsExactly(asker);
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
	void allowsOnlyCompletionAfterAnEventEnds() {
		var started = answers.start(group, host);
		jdbc.update("UPDATE chat_rooms SET status = 'ENDED' WHERE id = ?", room);
		reject(() -> answers.start(group, host), HttpStatus.CONFLICT);
		assertThat(status()).isEqualTo("ANSWERING");
		assertThat(answers.end(group, host).startedAt()).isEqualTo(started.startedAt());
		reject(() -> answers.start(group, host), HttpStatus.CONFLICT);
		assertThat(recipients()).hasSize(1);
	}

	@Test
	void rollsBackTheGroupIfNotificationInsertionFails() {
		jdbc.execute("ALTER TABLE notifications ADD CONSTRAINT reject_insert CHECK (false) NOT VALID");
		try {
			assertThatThrownBy(() -> answers.start(group, host)).isInstanceOf(DataIntegrityViolationException.class);
			assertThat(recipients()).isEmpty();
			assertThat(status()).isEqualTo("OPEN");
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
		return jdbc.queryForObject("SELECT status FROM question_groups WHERE id = ?", String.class, group);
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
