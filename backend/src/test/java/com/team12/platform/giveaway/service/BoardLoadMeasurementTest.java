package com.team12.platform.giveaway.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.test.context.ActiveProfiles;

import com.team12.platform.giveaway.repository.BoardRepository;
import com.team12.platform.room.service.RoomParticipationService;

/**
 * 발표 직후 현황판·본인 당첨 조회 몰림(RES-02)을 실제 PostgreSQL로 측정한다. 한 행사에 당첨자 100명·참여자 200명을 두고
 * 40개 스레드로 현황판과 본인 당첨 조회를 1,000건씩 번갈아 동시에 요청해, 보관 시간 1초와 0초(진행 중 조회 공유만)의 경로별 지연 분포,
 * DB 현황판 조회 수, 권한 확인을 포함한 전체 SQL 실행 수를 비교한다. 입장 권한은 두 경우 모두 매 요청 DB로 확인한다.
 * HTTP·네트워크를 거치지 않는 서비스 계층 측정이다.
 */
@ActiveProfiles("api")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = "FLYWAY_ENABLED=true")
class BoardLoadMeasurementTest {
	private static final int THREADS = 40;
	private static final int REQUESTS = 2_000;
	private static final int WINNERS = 100;
	private static final int PARTICIPANTS = 200;

	@Autowired
	private RoomParticipationService participation;

	@Autowired
	private BoardRepository boardRepository;

	@Autowired
	private JdbcTemplate database;

	@Autowired
	private WinnerCouponService wins;

	private final List<Long> participants = new ArrayList<>();
	private long hostId;
	private long roomId;

	@BeforeEach
	void setUp() {
		hostId = insertUser("host");
		roomId = database.queryForObject("""
			INSERT INTO chat_rooms (host_id, title, join_code, status, started_at) VALUES (?, '부하', ?, 'LIVE', now())
			RETURNING id
			""", Long.class, hostId, "M" + System.nanoTime());
		for (int i = 0; i < PARTICIPANTS; i++) {
			long userId = insertUser("참여자" + i);
			participants.add(userId);
			database.update("INSERT INTO chat_room_participants (chat_room_id, user_id) VALUES (?, ?)", roomId, userId);
		}
		long giveaway = database.queryForObject("""
			INSERT INTO giveaways (chat_room_id, type, prize_name, capacity, winner_count, status, opens_at, ended_at)
			VALUES (?, 'FIRST_COME', '커피', ?, ?, 'CLOSED', now(), now()) RETURNING id
			""", Long.class, roomId, WINNERS, WINNERS);
		for (int rank = 1; rank <= WINNERS; rank++) {
			long winnerId = database.queryForObject("""
				INSERT INTO giveaway_winners (giveaway_id, user_id, win_rank, status) VALUES (?, ?, ?, 'ASSIGNED')
				RETURNING id
				""", Long.class, giveaway, participants.get(rank - 1), rank);
			database.update("""
				INSERT INTO coupons (giveaway_id, winner_id, code, image_key, status, assigned_at)
				VALUES (?, ?, ?, 'image', 'ASSIGNED', now())
				""", giveaway, winnerId, (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", ""));
		}
	}

	@AfterEach
	void cleanUp() {
		String giveaways = "SELECT id FROM giveaways WHERE chat_room_id = " + roomId;
		database.update("DELETE FROM coupons WHERE giveaway_id IN (" + giveaways + ")");
		database.update("DELETE FROM giveaway_winners WHERE giveaway_id IN (" + giveaways + ")");
		database.update("DELETE FROM giveaways WHERE chat_room_id = ?", roomId);
		database.update("DELETE FROM chat_room_participants WHERE chat_room_id = ?", roomId);
		database.update("DELETE FROM chat_rooms WHERE id = ?", roomId);
		database.update("DELETE FROM users WHERE id = ?", hostId);
		participants.forEach(id -> database.update("DELETE FROM users WHERE id = ?", id));
	}

	@Test
	void measuresBoardAndMyWinsLatencyAndDatabaseStatementsWithAndWithoutTheShortCache() throws Exception {
		var warmup = measure(Duration.ofSeconds(1));
		var cached = measure(Duration.ofSeconds(1));
		// 보관 시간 0: 끝난 응답은 보관하지 않고 진행 중인 조회만 함께 기다린다.
		var sharedOnly = measure(Duration.ZERO);

		System.out.printf("[RES-02 측정] warmup  %s%n", warmup);
		System.out.printf("[RES-02 측정] cache1s %s%n", cached);
		System.out.printf("[RES-02 측정] ttl0    %s%n", sharedOnly);

		assertThat(cached.board().p99()).isLessThan(Duration.ofSeconds(1));
		assertThat(cached.wins().p99()).isLessThan(Duration.ofSeconds(1));
		long allowedReads = (long)Math.ceil(cached.elapsed().toMillis() / 1000.0) + 1;
		assertThat(cached.boardReads()).isLessThanOrEqualTo(allowedReads);
		assertThat(sharedOnly.boardReads()).isGreaterThan(cached.boardReads()).isLessThan(REQUESTS / 2);
		assertThat(cached.statements()).isLessThan(sharedOnly.statements());
	}

	/**
	 * 발표 직후처럼 참여자가 현황판과 본인 당첨 조회를 번갈아 보낸다. 권한 확인을 포함해 이 구간에 실행된 SQL 수를 센다.
	 */
	private Result measure(Duration ttl) throws Exception {
		// 스프링 프록시는 spy로 감쌀 수 없어, 실제 리포지토리에 위임하는 목으로 호출 수를 센다.
		var repository = mock(BoardRepository.class, delegatesTo(boardRepository));
		var service = new BoardService(participation, repository, ttl);
		var boardLatencies = Collections.synchronizedList(new ArrayList<Long>(REQUESTS));
		var winsLatencies = Collections.synchronizedList(new ArrayList<Long>(REQUESTS));
		var start = new CountDownLatch(1);
		Callable<Void> client = () -> {
			start.await();
			for (int i = 0; i < REQUESTS / THREADS; i++) {
				long userId = participants.get(ThreadLocalRandom.current().nextInt(PARTICIPANTS));
				long began = System.nanoTime();
				if (i % 2 == 0) {
					service.findBoard(userId, roomId);
					boardLatencies.add(System.nanoTime() - began);
				} else {
					wins.findWins(userId, roomId);
					winsLatencies.add(System.nanoTime() - began);
				}
			}
			return null;
		};
		List<Future<Void>> clients = new ArrayList<>();
		long began;
		long statementsBefore = StatementCounting.STATEMENTS.get();
		try (var executor = Executors.newFixedThreadPool(THREADS)) {
			for (int i = 0; i < THREADS; i++) {
				clients.add(executor.submit(client));
			}
			began = System.nanoTime();
			start.countDown();
			for (var future : clients) {
				future.get();
			}
		}
		var elapsed = Duration.ofNanos(System.nanoTime() - began);
		long statements = StatementCounting.STATEMENTS.get() - statementsBefore;
		long reads = mockingDetails(repository).getInvocations().stream()
			.filter(invocation -> invocation.getMethod().getName().equals("findBoard")).count();
		return new Result(REQUESTS, elapsed, Latency.of(boardLatencies), Latency.of(winsLatencies), reads,
			statements);
	}

	private static long percentile(List<Long> sorted, double rank) {
		return sorted.get(Math.min(sorted.size() - 1, (int)Math.ceil(rank * sorted.size()) - 1));
	}

	private long insertUser(String nickname) {
		return database.queryForObject("""
			INSERT INTO users (provider, provider_subject, nickname) VALUES ('google', ?, ?) RETURNING id
			""", Long.class, "load-" + System.nanoTime() + "-" + nickname, nickname);
	}

	record Latency(Duration p50, Duration p99) {
		static Latency of(List<Long> latencies) {
			var sorted = latencies.stream().sorted().toList();
			return new Latency(Duration.ofNanos(percentile(sorted, 0.50)), Duration.ofNanos(percentile(sorted, 0.99)));
		}

		@Override
		public String toString() {
			return "p50=%.2fms p99=%.2fms".formatted(p50.toNanos() / 1e6, p99.toNanos() / 1e6);
		}
	}

	/**
	 * @param statements 측정 구간에 실행된 SQL 수(권한 확인·현황판·본인 당첨 조회)
	 */
	record Result(int requests, Duration elapsed, Latency board, Latency wins, long boardReads, long statements) {
		@Override
		public String toString() {
			return "requests=%d elapsed=%dms throughput=%.0f/s board[%s] wins[%s] boardReads=%d sqlStatements=%d"
				.formatted(requests, elapsed.toMillis(), requests / (elapsed.toNanos() / 1e9), board, wins, boardReads,
					statements);
		}
	}

	/**
	 * 측정 구간의 SQL 실행 수를 세기 위해 DataSource를 감싼다. 커넥션에서 만든 문장(prepare·create) 수를 센다.
	 */
	@TestConfiguration
	static class StatementCounting {
		static final AtomicLong STATEMENTS = new AtomicLong();

		@Bean
		static BeanPostProcessor countStatements() {
			return new BeanPostProcessor() {
				@Override
				public Object postProcessAfterInitialization(Object bean, String beanName) {
					return bean instanceof DataSource source && !(bean instanceof CountingDataSource)
						? new CountingDataSource(source)
						: bean;
				}
			};
		}
	}

	static final class CountingDataSource extends DelegatingDataSource {
		CountingDataSource(DataSource target) {
			super(target);
		}

		@Override
		public Connection getConnection() throws SQLException {
			return counting(super.getConnection());
		}

		@Override
		public Connection getConnection(String username, String password) throws SQLException {
			return counting(super.getConnection(username, password));
		}

		private static Connection counting(Connection target) {
			return (Connection)Proxy.newProxyInstance(Connection.class.getClassLoader(),
				new Class<?>[] {Connection.class},
				(proxy, method, args) -> {
					String name = method.getName();
					if (name.startsWith("prepare") || "createStatement".equals(name)) {
						StatementCounting.STATEMENTS.incrementAndGet();
					}
					try {
						return method.invoke(target, args);
					} catch (InvocationTargetException ex) {
						throw ex.getCause();
					}
				});
		}
	}
}
