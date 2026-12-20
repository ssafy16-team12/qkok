package com.team12.platform.giveaway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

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
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

import com.team12.platform.chat.lua.ChatKeys;
import com.team12.platform.common.exception.ApiException;
import com.team12.platform.giveaway.service.BoardService;
import com.team12.platform.giveaway.service.BoardService.BoardWinner;
import com.team12.platform.giveaway.service.GiveawayService;
import com.team12.platform.giveaway.service.WinnerCouponService;
import com.team12.platform.persist.PersisterLease;
import com.team12.platform.room.service.RoomEndService;

/**
 * OPS-16 C 파트 통합 검증(SPEC 20장 A5·A8·A17·A18·A19). 하나의 컨텍스트에 API와 Worker를 함께 띄우고, 경품 API → 실제 채팅 접수
 * Lua → 실제로 도는 Persister(선착순 판정)·추첨 Worker → 쿠폰 배정·당첨 알림·현황판·내 당첨까지 한 흐름으로 실제 PostgreSQL·Redis에서
 * 확인한다. 모든 시나리오 끝에 지급 정합성 불변 조건을 검사한다.
 *
 * <p>쿠폰은 이미지 저장소 없이 DB에 직접 넣는다(등록 API는 GIFT 테스트가 검증). 채팅 전파·AI·Push 발송은 각 파트 검증을 따른다.
 *
 * <p>Persister와 추첨 Worker를 실제로 돌리므로, 클래스가 끝나면 컨텍스트를 닫아 Worker를 멈춘다. 캐시된 채로 남으면 추첨 Worker가
 * 같은 DB를 쓰는 다른 테스트의 마감된 랜덤 경품을 먼저 추첨할 수 있다.
 */
@ActiveProfiles({"api", "persister"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
	"FLYWAY_ENABLED=true", "spring.flyway.enabled=true", "spring.data.redis.database=14",
	"qkok.persister.scan-interval=100ms", "qkok.persister.lease-renew-interval=100ms",
	"qkok.persister.poll-interval=50ms", "qkok.persister.idle-timeout=1s", "qkok.giveaway.draw.interval=100ms",
	"qkok.stream-cleanup.enabled=false", "spring.datasource.hikari.maximum-pool-size=8"
})
class GiveawayEndToEndIntegrationTest {
	private static final Duration WAIT = Duration.ofSeconds(15);
	private static final int PARTICIPANTS = 8;

	@Autowired
	private GiveawayService giveaways;

	@Autowired
	private BoardService boards;

	@Autowired
	private WinnerCouponService wins;

	@Autowired
	private RoomEndService rooms;

	@Autowired
	private JdbcTemplate database;

	@Autowired
	private StringRedisTemplate redis;

	@SuppressWarnings("rawtypes")
	private final RedisScript<List> accept = RedisScript.of(new ClassPathResource("lua/accept_chat.lua"), List.class);
	private final List<Long> users = new ArrayList<>();
	private final List<Long> participants = new ArrayList<>();
	private long hostId;
	private long roomId;

	@BeforeEach
	void setUp() {
		hostId = insertUser("호스트");
		roomId = database.queryForObject("""
			INSERT INTO chat_rooms (host_id, title, join_code, status, started_at) VALUES (?, '통합 행사', ?, 'LIVE', now())
			RETURNING id
			""", Long.class, hostId, "I" + System.nanoTime());
		join(hostId);
		for (int i = 0; i < PARTICIPANTS; i++) {
			long userId = insertUser("참여자" + i);
			participants.add(userId);
			join(userId);
		}
	}

	@AfterEach
	void cleanUp() {
		// 테스트가 중간에 실패해도 저장을 멈춘 임대가 남지 않게 먼저 푼다.
		redis.delete(PersisterLease.key(roomId));
		// 접수가 끝난 뒤 Persister가 묶음을 마칠 때까지 기다려야 행을 지울 수 있다.
		waitUntil(() -> !hasUnsavedChats());
		String giveawayIds = "SELECT id FROM giveaways WHERE chat_room_id = " + roomId;
		database.update("DELETE FROM notifications WHERE event_id = ?", roomId);
		database.update("DELETE FROM coupons WHERE giveaway_id IN (" + giveawayIds + ")");
		database.update("DELETE FROM giveaway_winners WHERE giveaway_id IN (" + giveawayIds + ")");
		database.update("DELETE FROM giveaway_entries WHERE giveaway_id IN (" + giveawayIds + ")");
		database.update("DELETE FROM giveaways WHERE chat_room_id = ?", roomId);
		database.update("DELETE FROM chat_messages WHERE chat_room_id = ?", roomId);
		database.update("DELETE FROM room_cursor WHERE chat_room_id = ?", roomId);
		database.update("DELETE FROM chat_room_participants WHERE chat_room_id = ?", roomId);
		database.update("DELETE FROM chat_rooms WHERE id = ?", roomId);
		users.forEach(id -> database.update("DELETE FROM users WHERE id = ?", id));
		redis.execute((org.springframework.data.redis.core.RedisCallback<Void>)connection -> {
			connection.serverCommands().flushDb();
			return null;
		});
	}

	/** A5·A17: 재고가 정원보다 적은 선착순에 동시 접수·재전송·시작 전 채팅·호스트 채팅이 섞인다. */
	@Test
	void firstComeAwardsUpToTheStartStockInAcceptanceOrderUnderConcurrentChats() throws Exception {
		long giveaway = giveaways.prepare(hostId, roomId, "FIRST_COME", "커피", 5).id();
		insertCoupons(giveaway, 3, "NULL");
		long early = participants.getFirst();
		assertThat(chat(early, UUID.randomUUID().toString())).isEqualTo("OK");

		var started = giveaways.start(hostId, giveaway);
		// 중복 시작은 같은 경계를 돌려준다.
		assertThat(giveaways.start(hostId, giveaway).opensAt().toInstant()).isEqualTo(started.opensAt().toInstant());
		chat(hostId, UUID.randomUUID().toString());
		var entrants = participants.subList(1, PARTICIPANTS);
		chatConcurrently(entrants, true);

		waitUntil(() -> "CLOSED".equals(status(giveaway)));

		var winners = winners(giveaway);
		assertThat(winners).hasSize(3);
		assertThat(winners).doesNotContain(early, hostId).isSubsetOf(entrants);
		// 순위는 시작 뒤 각 참여자의 첫 접수 순번 순이다.
		assertThat(winners).isEqualTo(firstAcceptedAfterStart(giveaway, 3));
		assertThat(database.queryForObject("SELECT winner_count FROM giveaways WHERE id = ?", Integer.class, giveaway))
			.isEqualTo(3);

		var board = boards.findBoard(participants.getLast(), roomId).giveaways().getFirst();
		assertThat(board.status()).isEqualTo("CLOSED");
		assertThat(board.winners()).hasSize(3).allSatisfy(winner -> assertThat(winner).extracting(
			BoardWinner::deliveryStatus, BoardWinner::claimStatus).containsExactly("DELIVERED", "UNCLAIMED"));
		assertThat(board.winners()).allSatisfy(winner -> assertThat(winner.maskedNickname()).endsWith("***"));
		assertThat(wins.findWins(winners.getFirst(), roomId)).singleElement()
			.satisfies(win -> assertThat(win.winRank()).isEqualTo(1));
		assertThat(wins.findWins(early, roomId)).isEmpty();
		assertPayoutInvariants();
	}

	/** A17: 시작 재고가 0이면 시작을 거절하고 채팅이 와도 당첨이 없다. 시작 뒤 쿠폰이 만료되면 당첨 없이 마감한다. */
	@Test
	void refusesToStartWithoutStockAndClosesWithoutWinnersWhenTheStockExpires() throws Exception {
		long empty = giveaways.prepare(hostId, roomId, "FIRST_COME", "빈 경품", 3).id();
		assertThatThrownBy(() -> giveaways.start(hostId, empty)).isInstanceOfSatisfying(ApiException.class,
			error -> assertThat(error.code()).isEqualTo("NO_AVAILABLE_COUPON"));
		chatConcurrently(participants, false);
		waitUntil(() -> !hasUnsavedChats());
		assertThat(status(empty)).isEqualTo("SCHEDULED");
		assertThat(winners(empty)).isEmpty();
		database.update("UPDATE giveaways SET status = 'CANCELLED', ended_at = now() WHERE id = ?", empty);

		long expiring = giveaways.prepare(hostId, roomId, "FIRST_COME", "만료 쿠폰", 3).id();
		insertCoupons(expiring, 2, "clock_timestamp() + interval '1 second'");
		giveaways.start(hostId, expiring);
		Thread.sleep(1_500);
		chatConcurrently(participants, false);

		// 배정 시각에 유효한 쿠폰이 없으므로 당첨·지급·알림 없이 마감한다.
		waitUntil(() -> "CLOSED".equals(status(expiring)));
		assertThat(winners(expiring)).isEmpty();
		assertPayoutInvariants();
	}

	/** A8·A18: 랜덤은 마감 경계까지의 고유 후보 중 min(정원, 후보, 재고)명을 뽑는다. 마감 뒤 채팅은 후보가 아니다. */
	@Test
	void randomDrawsAtMostStockFromUniqueCandidatesUpToTheCutoff() throws Exception {
		long giveaway = giveaways.prepare(hostId, roomId, "RANDOM", "케이크", 5).id();
		insertCoupons(giveaway, 2, "NULL");
		var candidates = participants.subList(0, 3);
		chatConcurrently(candidates, true);
		chat(hostId, UUID.randomUUID().toString());

		giveaways.close(hostId, giveaway);
		long late = participants.getLast();
		chat(late, UUID.randomUUID().toString());

		waitUntil(() -> "DRAWN".equals(status(giveaway)));

		assertThat(database.queryForList("SELECT user_id FROM giveaway_entries WHERE giveaway_id = ?", Long.class,
			giveaway)).containsExactlyInAnyOrderElementsOf(candidates);
		assertThat(winners(giveaway)).hasSize(2).isSubsetOf(candidates).doesNotContain(late, hostId);
		assertThat(boards.findBoard(late, roomId).giveaways().getFirst().winners()).hasSize(2);
		assertPayoutInvariants();
	}

	/** A8: 후보가 없으면 당첨 0명으로 추첨을 끝낸다. */
	@Test
	void randomWithoutCandidatesFinishesWithNoWinner() {
		long giveaway = giveaways.prepare(hostId, roomId, "RANDOM", "케이크", 3).id();
		insertCoupons(giveaway, 3, "NULL");
		chat(hostId, UUID.randomUUID().toString());

		giveaways.close(hostId, giveaway);

		waitUntil(() -> "DRAWN".equals(status(giveaway)));
		assertThat(winners(giveaway)).isEmpty();
		assertPayoutInvariants();
	}

	/**
	 * A19: 선착순 당첨이 확정된 뒤, 저장이 밀려 랜덤이 아직 추첨 전({@code CLOSED})인 상태에서 채팅이 몰리는 중에 행사를 종료한다.
	 * 종료 전 확정된 선착순 당첨·배정·알림은 그대로 남고 종료 뒤 새 당첨은 없으며, 마감된 랜덤은 종료 뒤 저장이 마감 경계에 닿으면
	 * 추첨한다. 저장 지연은 복구 도구처럼 Persister 임대를 잡아 만든다.
	 */
	@Test
	void endingTheEventDuringJudgingKeepsConfirmedResultsAndStillDrawsTheClosedRandom() throws Exception {
		long firstCome = giveaways.prepare(hostId, roomId, "FIRST_COME", "커피", PARTICIPANTS).id();
		insertCoupons(firstCome, PARTICIPANTS, "NULL");
		giveaways.start(hostId, firstCome);
		chatConcurrently(participants.subList(0, 3), false);
		waitUntil(() -> winners(firstCome).size() == 3 && !hasUnsavedChats());
		var confirmed = payoutRecords(firstCome);

		// 저장을 멈춘다. 맡고 있던 Persister는 다음 연장에서 임대를 잃는다.
		redis.opsForValue().set(PersisterLease.key(roomId), "e2e-hold");
		Thread.sleep(300);
		long random = giveaways.prepare(hostId, roomId, "RANDOM", "케이크", 2).id();
		insertCoupons(random, 2, "NULL");
		chatConcurrently(participants.subList(3, 7), false);
		// 랜덤 후보는 생성 시점과 관계없이 마감 경계까지 채팅한 모든 참여자다(SPEC 16.4).
		var candidates = participants.subList(0, 7);
		giveaways.close(hostId, random);
		Thread.sleep(500);
		assertThat(status(random)).as("저장이 마감 경계에 닿기 전에는 추첨하지 않음").isEqualTo("CLOSED");

		try (var executor = Executors.newFixedThreadPool(2)) {
			var start = new CountDownLatch(1);
			Future<?> chats = executor.submit(() -> {
				await(start);
				chatConcurrently(participants, false);
				return null;
			});
			Future<?> end = executor.submit(() -> {
				await(start);
				return rooms.end(roomId, hostId);
			});
			start.countDown();
			chats.get(WAIT.toSeconds(), TimeUnit.SECONDS);
			end.get(WAIT.toSeconds(), TimeUnit.SECONDS);
		}
		assertThat(status(firstCome)).isEqualTo("CANCELLED");
		assertThat(status(random)).as("종료 시점에는 아직 추첨 전").isEqualTo("CLOSED");
		assertThat(payoutRecords(firstCome)).isEqualTo(confirmed);

		// 저장을 재개한다. 밀린 채팅을 저장해도 취소된 선착순에는 새 당첨이 없고, 랜덤은 마감 경계까지 저장된 뒤 추첨한다.
		redis.delete(PersisterLease.key(roomId));
		waitUntil(() -> !hasUnsavedChats());
		waitUntil(() -> "DRAWN".equals(status(random)));

		assertThat(payoutRecords(firstCome)).as("종료 전 확정된 당첨·배정·알림 보존").isEqualTo(confirmed);
		assertThat(winners(random)).hasSize(2).isSubsetOf(candidates);
		// 종료 경계 뒤에 접수된 채팅은 없다.
		String endStreamId = database.queryForObject("SELECT end_stream_id FROM chat_rooms WHERE id = ?", String.class,
			roomId);
		assertThat(redis.opsForStream().range(ChatKeys.chat(roomId),
			org.springframework.data.domain.Range.leftOpen(endStreamId, "+"))).isEmpty();
		assertThat(chat(participants.getFirst(), UUID.randomUUID().toString())).isEqualTo("ENDED");
		assertPayoutInvariants();
	}

	/**
	 * 지급 정합성 불변 조건: 당첨자마다 배정 쿠폰 1장, 당첨·지급 알림은 쿠폰이 배정된 당첨에만 하나씩(발송 대기), 당첨 수 컬럼 일치,
	 * 호스트 당첨 없음, 같은 경품에서 사용자 중복 당첨 없음.
	 */
	private void assertPayoutInvariants() {
		assertThat(database.queryForObject("""
			SELECT count(*) FROM giveaway_winners w JOIN giveaways g ON g.id = w.giveaway_id
			WHERE g.chat_room_id = ?
				AND (SELECT count(*) FROM coupons c WHERE c.winner_id = w.id AND c.status = 'ASSIGNED') <> 1
			""", Integer.class, roomId)).as("쿠폰 1장이 아닌 당첨").isZero();
		assertThat(database.queryForObject("""
			SELECT count(*) FROM coupons c JOIN giveaways g ON g.id = c.giveaway_id
			WHERE g.chat_room_id = ? AND (c.status = 'ASSIGNED') <> (c.winner_id IS NOT NULL)
			""", Integer.class, roomId)).as("당첨 없이 배정되거나 배정 없이 연결된 쿠폰").isZero();
		Map<String, Object> counts = database.queryForMap("""
			SELECT
				(SELECT count(*) FROM giveaway_winners w JOIN giveaways g ON g.id = w.giveaway_id
					WHERE g.chat_room_id = :room) AS winners,
				(SELECT count(*) FROM notifications WHERE event_id = :room AND type = 'WON') AS won,
				(SELECT count(*) FROM notifications WHERE event_id = :room AND type = 'COUPON_ASSIGNED') AS assigned,
				(SELECT count(*) FROM notifications WHERE event_id = :room AND type IN ('WON', 'COUPON_ASSIGNED')
					AND (push_status IS DISTINCT FROM 'PENDING' OR payload IS NULL OR due_at IS NULL)) AS not_queued
			""".replace(":room", Long.toString(roomId)));
		assertThat(counts.get("won")).as("당첨 알림 수").isEqualTo(counts.get("winners"));
		assertThat(counts.get("assigned")).as("지급 알림 수").isEqualTo(counts.get("winners"));
		assertThat(counts.get("not_queued")).as("발송 대기가 아닌 당첨 알림").isEqualTo(0L);
		assertThat(database.queryForObject("""
			SELECT count(*) FROM notifications n
			WHERE n.event_id = ? AND n.type = 'WON'
				AND NOT EXISTS (SELECT 1 FROM coupons c WHERE c.winner_id = n.ref_id AND c.status = 'ASSIGNED')
			""", Integer.class, roomId)).as("쿠폰 없는 당첨 알림").isZero();
		assertThat(database.queryForObject(
			"""
				SELECT count(*) FROM giveaways g
				WHERE g.chat_room_id = ?
					AND g.winner_count <> (SELECT count(*) FROM giveaway_winners w WHERE w.giveaway_id = g.id)
				""",
			Integer.class, roomId)).as("당첨 수 컬럼 불일치").isZero();
		assertThat(database.queryForObject("""
			SELECT count(*) FROM giveaway_winners w JOIN giveaways g ON g.id = w.giveaway_id
			WHERE g.chat_room_id = ? AND w.user_id = ?
			""", Integer.class, roomId, hostId)).as("호스트 당첨").isZero();
	}

	/** 한 경품의 당첨·배정 쿠폰·당첨 알림 기록. 종료 전후 비교에 쓴다. */
	private List<Map<String, Object>> payoutRecords(long giveaway) {
		return database.queryForList("""
			SELECT w.id AS winner_id, w.user_id, w.win_rank, w.status AS winner_status, c.id AS coupon_id,
				c.status AS coupon_status,
				(SELECT string_agg(n.type || ':' || n.ref_id, ',' ORDER BY n.id) FROM notifications n
					WHERE n.user_id = w.user_id AND n.ref_id IN (w.id, c.id)) AS notifications
			FROM giveaway_winners w JOIN coupons c ON c.winner_id = w.id
			WHERE w.giveaway_id = ?
			ORDER BY w.win_rank
			""", giveaway);
	}

	/** 참여자마다 한 번씩 동시에 보낸다. {@code resend}면 같은 clientMsgId로 한 번 더 보낸다(응답 유실 뒤 재전송). */
	private void chatConcurrently(List<Long> senders, boolean resend) throws Exception {
		var start = new CountDownLatch(1);
		List<Future<List<String>>> results = new ArrayList<>();
		try (var executor = Executors.newFixedThreadPool(senders.size())) {
			for (long userId : senders) {
				results.add(executor.submit(() -> {
					await(start);
					String clientMsgId = UUID.randomUUID().toString();
					var statuses = new ArrayList<String>();
					statuses.add(chat(userId, clientMsgId));
					if (resend) {
						statuses.add(chat(userId, clientMsgId));
					}
					return statuses;
				}));
			}
			start.countDown();
			for (var result : results) {
				var statuses = result.get(WAIT.toSeconds(), TimeUnit.SECONDS);
				if (resend) {
					assertThat(statuses.getLast()).isIn("DUP", "ENDED");
				}
			}
		}
	}

	/** 실제 접수 서비스와 같은 키 6개·인자 8개로 접수 Lua를 부른다. */
	private String chat(long userId, String clientMsgId) {
		List<?> result = redis.execute(accept, List.of(ChatKeys.seq(roomId), ChatKeys.chat(roomId),
			ChatKeys.ended(roomId), ChatKeys.rateLimit(roomId, userId), ChatKeys.dedup(roomId, userId, clientMsgId),
			ChatKeys.paused(roomId)), Long.toString(userId), "참여자", "채팅", clientMsgId, "1000", "60000", "600000",
			"0");
		return String.valueOf(result.getFirst());
	}

	private List<Long> firstAcceptedAfterStart(long giveaway, int limit) {
		return database.queryForList("""
			SELECT m.user_id FROM chat_messages m
			JOIN giveaways g ON g.id = ?
			WHERE m.chat_room_id = ? AND m.chat_seq > g.opens_seq AND m.user_id <> ?
			GROUP BY m.user_id ORDER BY min(m.chat_seq) LIMIT ?
			""", Long.class, giveaway, roomId, hostId, limit);
	}

	private boolean hasUnsavedChats() {
		var last = redis.opsForStream().reverseRange(ChatKeys.chat(roomId),
			org.springframework.data.domain.Range.unbounded(),
			org.springframework.data.redis.connection.Limit.limit().count(1));
		if (last == null || last.isEmpty()) {
			return false;
		}
		String lastId = last.getFirst().getId().getValue();
		return database.queryForList("SELECT last_stream_id FROM room_cursor WHERE chat_room_id = ?", String.class,
			roomId).stream().noneMatch(lastId::equals);
	}

	private String status(long giveaway) {
		return database.queryForObject("SELECT status FROM giveaways WHERE id = ?", String.class, giveaway);
	}

	private List<Long> winners(long giveaway) {
		return database.queryForList("SELECT user_id FROM giveaway_winners WHERE giveaway_id = ? ORDER BY win_rank",
			Long.class, giveaway);
	}

	private void insertCoupons(long giveaway, int count, String expiresAt) {
		for (int i = 0; i < count; i++) {
			database.update("INSERT INTO coupons (giveaway_id, code, image_key, expires_at) VALUES (?, ?, 'image', %s)"
				.formatted(expiresAt), giveaway, (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", ""));
		}
	}

	private void join(long userId) {
		database.update("INSERT INTO chat_room_participants (chat_room_id, user_id) VALUES (?, ?)", roomId, userId);
	}

	private long insertUser(String nickname) {
		long id = database.queryForObject("""
			INSERT INTO users (provider, provider_subject, nickname) VALUES ('google', ?, ?) RETURNING id
			""", Long.class, "e2e-" + System.nanoTime(), nickname);
		users.add(id);
		return id;
	}

	private static void await(CountDownLatch latch) {
		try {
			assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(ex);
		}
	}

	private static void waitUntil(BooleanSupplier condition) {
		long deadline = System.nanoTime() + WAIT.toNanos();
		while (!condition.getAsBoolean()) {
			if (System.nanoTime() > deadline) {
				throw new AssertionError("조건을 " + WAIT.toSeconds() + "초 안에 만족하지 못했습니다.");
			}
			try {
				Thread.sleep(50);
			} catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new AssertionError(ex);
			}
		}
	}
}
