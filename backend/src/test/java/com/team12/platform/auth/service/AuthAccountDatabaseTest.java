package com.team12.platform.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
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
import org.springframework.transaction.support.TransactionTemplate;

import com.team12.platform.auth.service.AuthAccountService.Withdrawal;
import com.team12.platform.room.repository.RoomRepository;

@ActiveProfiles("api")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = "FLYWAY_ENABLED=false")
class AuthAccountDatabaseTest {
	private static final String SCHEMA = "auth_login_" + UUID.randomUUID().toString().replace("-", "");

	@Autowired
	private AuthAccountService accounts;

	@Autowired
	private JdbcTemplate database;

	@Autowired
	private RoomRepository rooms;

	@Autowired
	private TransactionTemplate transactions;

	@DynamicPropertySource
	static void configureSchema(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.hikari.schema", () -> SCHEMA);
	}

	@BeforeAll
	static void createSchema(
		@Autowired
		JdbcTemplate database,
		@Autowired
		DataSource dataSource) {
		database.execute("CREATE SCHEMA " + SCHEMA);
		new ResourceDatabasePopulator(new ClassPathResource("db/migration/V2__create_core_schema.sql"),
			new ClassPathResource("db/migration/V7__add_answer_notifications.sql"),
			new ClassPathResource("db/migration/V12__add_push_delivery.sql"),
			new ClassPathResource("db/migration/V17__add_user_withdrawal.sql"))
			.execute(dataSource);
	}

	@AfterAll
	static void dropSchema(
		@Autowired
		JdbcTemplate database) {
		database.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
	}

	@Test
	void reusesAnExistingAccountAndNickname() {
		long original = accounts.signInWithGoogle("repeat-login", " 첫 닉네임 ");

		assertThat(accounts.signInWithGoogle("repeat-login", "새 Google 이름")).isEqualTo(original);
		assertThat(accounts.currentUser(original)).hasValueSatisfying(user -> {
			assertThat(user.nickname()).isEqualTo("첫 닉네임");
			assertThat(user.provider()).isEqualTo("google");
		});
	}

	@Test
	void concurrentGoogleLoginsReturnTheSameUser() throws Exception {
		var start = new CyclicBarrier(2);
		try (var workers = Executors.newFixedThreadPool(2)) {
			var first = workers.submit(() -> {
				start.await(5, TimeUnit.SECONDS);
				return accounts.signInWithGoogle("concurrent-login", null);
			});
			var second = workers.submit(() -> {
				start.await(5, TimeUnit.SECONDS);
				return accounts.signInWithGoogle("concurrent-login", null);
			});
			long id = first.get(10, TimeUnit.SECONDS);
			assertThat(second.get(10, TimeUnit.SECONDS)).isEqualTo(id);
			assertThat(accounts.currentUser(id))
				.hasValueSatisfying(user -> assertThat(user.nickname()).isEqualTo("큐콕 사용자"));
		}
		assertThat(database.queryForObject("SELECT count(*) FROM users WHERE provider_subject = ?", Integer.class,
			"concurrent-login")).isEqualTo(1);
	}

	@Test
	void updatesOnlyAValidNicknameOfAnActiveUser() {
		long id = accounts.signInWithGoogle("edit-nickname", "처음 이름");

		assertThat(accounts.updateNickname(id, "  새 닉네임  "))
			.hasValueSatisfying(user -> assertThat(user.nickname()).isEqualTo("새 닉네임"));
		for (String invalid : new String[] {null, "", "  가  ", "가".repeat(21), "줄\n바꿈"}) {
			assertThatThrownBy(() -> accounts.updateNickname(id, invalid)).isInstanceOf(InvalidNicknameException.class);
		}
		assertThat(accounts.updateNickname(id, "가나")).isPresent();
		assertThat(accounts.updateNickname(id, "😀".repeat(20))).isPresent();
		assertThat(accounts.updateNickname(Long.MAX_VALUE, "없는 사용자")).isEmpty();
		accounts.withdraw(id);
		assertThat(accounts.updateNickname(id, "탈퇴 후 수정")).isEmpty();
	}

	@Test
	void withdrawalAnonymizesTheUserAndKeepsEventRecords() {
		long host = accounts.signInWithGoogle("withdraw-host", "호스트");
		long id = accounts.signInWithGoogle("withdraw-me", "탈퇴할 사용자");
		long room = database.queryForObject("""
			INSERT INTO chat_rooms (host_id, title, join_code, status) VALUES (?, '행사', 'WITHDRAW01', 'ENDED')
			RETURNING id
			""", Long.class, host);
		database.update("INSERT INTO chat_room_participants (chat_room_id, user_id) VALUES (?, ?)", room, id);
		database.update(
			"""
				INSERT INTO push_subscriptions (user_id, endpoint, p256dh, auth) VALUES (?, 'https://push.example/a', 'k', 'a')
				""",
			id);
		database.update(
			"""
				INSERT INTO push_subscriptions (user_id, endpoint, p256dh, auth) VALUES (?, 'https://push.example/b', 'k', 'a')
				""",
			host);

		assertThat(accounts.withdraw(id)).isEqualTo(Withdrawal.WITHDRAWN);

		assertThat(accounts.currentUser(id)).isEmpty();
		var row = database.queryForMap("SELECT nickname, provider_subject, deleted_at FROM users WHERE id = ?", id);
		assertThat(row.get("nickname")).isEqualTo("탈퇴한 사용자");
		assertThat(row.get("provider_subject")).isEqualTo("withdrawn:" + id);
		assertThat(row.get("deleted_at")).isNotNull();
		assertThat(database.queryForObject("SELECT count(*) FROM push_subscriptions WHERE user_id = ?", Integer.class,
			id)).isZero();
		assertThat(database.queryForObject("SELECT count(*) FROM push_subscriptions WHERE user_id = ?", Integer.class,
			host)).isEqualTo(1);
		assertThat(database.queryForObject("SELECT count(*) FROM chat_room_participants WHERE user_id = ?",
			Integer.class, id)).isEqualTo(1);
		assertThat(accounts.withdraw(id)).isEqualTo(Withdrawal.ALREADY_WITHDRAWN);
		assertThat(accounts.withdraw(Long.MAX_VALUE)).isEqualTo(Withdrawal.NOT_FOUND);

		long again = accounts.signInWithGoogle("withdraw-me", "다시 가입");
		assertThat(again).isNotEqualTo(id);
		assertThat(accounts.currentUser(again))
			.hasValueSatisfying(user -> assertThat(user.nickname()).isEqualTo("다시 가입"));
	}

	@Test
	void hostOfAScheduledOrLiveEventCannotWithdraw() {
		for (String status : new String[] {"SCHEDULED", "LIVE"}) {
			long host = accounts.signInWithGoogle("active-host-" + status, "호스트");
			database.update("INSERT INTO chat_rooms (host_id, title, join_code, status) VALUES (?, '행사', ?, ?)", host,
				"ACTIVE" + status.charAt(0), status);

			assertThatThrownBy(() -> accounts.withdraw(host)).isInstanceOf(ActiveHostedEventException.class);
			assertThat(accounts.currentUser(host))
				.hasValueSatisfying(user -> assertThat(user.nickname()).isEqualTo("호스트"));
		}
	}

	@Test
	void withdrawalWaitsForAConcurrentEventCreationAndThenRefuses() throws Exception {
		long host = accounts.signInWithGoogle("racing-host", "호스트");
		var locked = new CountDownLatch(1);
		var release = new CountDownLatch(1);
		try (var workers = Executors.newFixedThreadPool(2)) {
			var creation = workers.submit(() -> transactions.execute(status -> {
				assertThat(rooms.lockActiveHost(host)).isTrue();
				rooms.insertRoom(host, "동시에 만든 행사", "RACING01");
				locked.countDown();
				await(release);
				return null;
			}));
			assertThat(locked.await(5, TimeUnit.SECONDS)).isTrue();
			var withdrawal = workers.submit(() -> accounts.withdraw(host));
			assertThatThrownBy(() -> withdrawal.get(300, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
			release.countDown();
			creation.get(5, TimeUnit.SECONDS);
			assertThatThrownBy(() -> withdrawal.get(5, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
				.hasCauseInstanceOf(ActiveHostedEventException.class);
		}
		assertThat(accounts.currentUser(host)).isPresent();

		long withdrawn = accounts.signInWithGoogle("withdrawn-host", "호스트");
		accounts.withdraw(withdrawn);
		Boolean hostLocked = transactions.execute(status -> rooms.lockActiveHost(withdrawn));
		assertThat(hostLocked).isFalse();
	}

	private static void await(CountDownLatch latch) {
		try {
			assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(ex);
		}
	}
}
