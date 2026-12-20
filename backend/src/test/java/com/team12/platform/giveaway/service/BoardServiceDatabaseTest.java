package com.team12.platform.giveaway.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import com.team12.platform.common.exception.ApiException;
import com.team12.platform.giveaway.repository.BoardRepository;
import com.team12.platform.giveaway.service.BoardService.BoardWinner;

/**
 * 실제 PostgreSQL로 행사 현황판(RES-01)과 짧은 캐시(RES-02)를 검증한다.
 */
@ActiveProfiles("api")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
	"FLYWAY_ENABLED=true", "qkok.board.cache-ttl=300ms", "spring.datasource.hikari.maximum-pool-size=4"
})
class BoardServiceDatabaseTest {
	@Autowired
	private BoardService service;

	@MockitoSpyBean
	private BoardRepository repository;

	@Autowired
	private JdbcTemplate database;

	private final List<Long> users = new ArrayList<>();
	private long hostId;
	private long participantId;
	private long roomId;
	private long firstCome;
	private long random;

	@BeforeEach
	void setUp() {
		hostId = insertUser("호스트");
		participantId = insertUser("참여자");
		roomId = database.queryForObject("""
			INSERT INTO chat_rooms (host_id, title, join_code, status, started_at, ended_at)
			VALUES (?, '행사', ?, 'ENDED', now() - interval '2 hours', now() - interval '1 hour') RETURNING id
			""", Long.class, hostId, "B" + System.nanoTime());
		database.update("INSERT INTO chat_room_participants (chat_room_id, user_id) VALUES (?, ?), (?, ?)", roomId,
			hostId, roomId, participantId);
		firstCome = database.queryForObject("""
			INSERT INTO giveaways (chat_room_id, type, prize_name, capacity, winner_count, status, opens_at, ended_at)
			VALUES (?, 'FIRST_COME', '아메리카노', 2, 2, 'CLOSED', now() - interval '90 minutes', now())
			RETURNING id
			""", Long.class, roomId);
		random = database.queryForObject("""
			INSERT INTO giveaways (chat_room_id, type, prize_name, capacity, status)
			VALUES (?, 'RANDOM', '케이크', 3, 'OPEN') RETURNING id
			""", Long.class, roomId);
		long second = insertUser("민");
		long first = insertUser("개발자짱");
		insertWinner(firstCome, second, 2, "ASSIGNED");
		insertWinner(firstCome, first, 1, "CLAIMED");
		clearInvocations(repository);
	}

	@AfterEach
	void cleanUp() {
		database.update("""
			DELETE FROM coupons WHERE giveaway_id IN (SELECT id FROM giveaways WHERE chat_room_id = ?)
			""", roomId);
		database.update("""
			DELETE FROM giveaway_winners WHERE giveaway_id IN (SELECT id FROM giveaways WHERE chat_room_id = ?)
			""", roomId);
		database.update("DELETE FROM giveaways WHERE chat_room_id = ?", roomId);
		database.update("DELETE FROM chat_room_participants WHERE chat_room_id = ?", roomId);
		database.update("DELETE FROM chat_rooms WHERE id = ?", roomId);
		users.forEach(id -> database.update("DELETE FROM users WHERE id = ?", id));
	}

	@Test
	void showsMaskedWinnersWithDeliveryAndClaimStatusInRankOrderAfterTheEventEnded() {
		var board = service.findBoard(participantId, roomId);

		assertThat(board.giveaways()).hasSize(2);
		var firstComeCard = board.giveaways().getFirst();
		assertThat(firstComeCard.giveawayId()).isEqualTo(firstCome);
		assertThat(firstComeCard.prizeName()).isEqualTo("아메리카노");
		assertThat(firstComeCard.type()).isEqualTo("FIRST_COME");
		assertThat(firstComeCard.status()).isEqualTo("CLOSED");
		assertThat(firstComeCard.winners()).containsExactly(
			new BoardWinner("개발***", "DELIVERED", "CLAIMED"),
			new BoardWinner("민***", "DELIVERED", "UNCLAIMED"));
		var randomCard = board.giveaways().getLast();
		assertThat(randomCard.giveawayId()).isEqualTo(random);
		assertThat(randomCard.winners()).isEmpty();
	}

	@Test
	void letsTheHostSeeTheSameBoard() {
		assertThat(service.findBoard(hostId, roomId)).isEqualTo(service.findBoard(participantId, roomId));
	}

	@Test
	void rejectsUsersWhoHaveNotJoinedAndMissingEvents() {
		long stranger = insertUser("외부인");

		assertError(() -> service.findBoard(stranger, roomId), "NOT_JOINED");
		assertError(() -> service.findBoard(participantId, Long.MAX_VALUE), "NOT_FOUND");
	}

	@Test
	void readsTheBoardFromTheDatabaseOncePerCacheWindow() throws InterruptedException {
		service.findBoard(participantId, roomId);
		service.findBoard(hostId, roomId);
		service.findBoard(participantId, roomId);
		verify(repository, times(1)).findBoard(anyLong());

		database.update("UPDATE giveaway_winners SET status = 'CLAIMED', claimed_at = now() WHERE giveaway_id = ?",
			firstCome);
		Thread.sleep(400);

		assertThat(service.findBoard(participantId, roomId).giveaways().getFirst().winners())
			.allMatch(winner -> "CLAIMED".equals(winner.claimStatus()));
		verify(repository, times(2)).findBoard(anyLong());
	}

	private void insertWinner(long giveaway, long userId, int rank, String status) {
		long winnerId = database.queryForObject("""
			INSERT INTO giveaway_winners (giveaway_id, user_id, win_rank, status, claimed_at)
			VALUES (?, ?, ?, ?, %s) RETURNING id
			""".formatted("CLAIMED".equals(status) ? "now()" : "NULL"), Long.class, giveaway, userId, rank, status);
		database.update("""
			INSERT INTO coupons (giveaway_id, winner_id, code, image_key, status, assigned_at)
			VALUES (?, ?, ?, 'image', 'ASSIGNED', now())
			""", giveaway, winnerId, (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", ""));
	}

	private long insertUser(String nickname) {
		long id = database.queryForObject("""
			INSERT INTO users (provider, provider_subject, nickname) VALUES ('google', ?, ?) RETURNING id
			""", Long.class, "board-" + System.nanoTime(), nickname);
		users.add(id);
		return id;
	}

	private static void assertError(ThrowingCallable call, String code) {
		assertThatThrownBy(call)
			.isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo(code));
	}
}
