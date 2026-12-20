package com.team12.platform.giveaway.selection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import com.team12.platform.giveaway.event.GiveawayEvents;
import com.team12.platform.giveaway.selection.RandomDrawService.Outcome;

/**
 * 실제 PostgreSQL에서 랜덤 추첨(PRIZE-09·11)과 쿠폰 지급(GIFT-04)을 검증한다. 채팅과 저장 위치는 직접 넣는다.
 */
@ActiveProfiles("persister")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
	"spring.flyway.enabled=true", "spring.data.redis.database=10", "qkok.persister.enabled=false",
	"qkok.giveaway.draw.enabled=false"
})
class RandomDrawServiceDatabaseTest {
	@Autowired
	private RandomDrawService drawService;

	@Autowired
	private JdbcTemplate database;

	@MockitoSpyBean
	private GiveawayEvents events;

	private final List<Long> users = new ArrayList<>();
	private long hostId;
	private long roomId;
	private int seq;

	@BeforeEach
	void setUp() {
		hostId = insertUser();
		roomId = database.queryForObject("""
			INSERT INTO chat_rooms (host_id, title, join_code, status, started_at) VALUES (?, '행사', ?, 'LIVE', now())
			RETURNING id
			""", Long.class, hostId, "D" + System.nanoTime());
		seq = 0;
	}

	@AfterEach
	void cleanUp() {
		String giveaways = "SELECT id FROM giveaways WHERE chat_room_id = " + roomId;
		database.update("DELETE FROM notifications WHERE event_id = ?", roomId);
		database.update("DELETE FROM coupons WHERE giveaway_id IN (" + giveaways + ")");
		database.update("DELETE FROM giveaway_winners WHERE giveaway_id IN (" + giveaways + ")");
		database.update("DELETE FROM giveaway_entries WHERE giveaway_id IN (" + giveaways + ")");
		database.update("DELETE FROM giveaways WHERE chat_room_id = ?", roomId);
		database.update("DELETE FROM chat_messages WHERE chat_room_id = ?", roomId);
		database.update("DELETE FROM room_cursor WHERE chat_room_id = ?", roomId);
		database.update("DELETE FROM chat_rooms WHERE id = ?", roomId);
		users.forEach(id -> database.update("DELETE FROM users WHERE id = ?", id));
	}

	@Test
	void drawsUpToCapacityFromCandidatesUpToTheCutoffAndAssignsCoupons() {
		long alice = insertUser();
		long bob = insertUser();
		long carol = insertUser();
		chat(alice);
		chat(hostId);
		chat(bob);
		chat(alice);
		chat(carol);
		long late = insertUser();
		long giveaway = closedRandom(2, seq, "5-0");
		chat(late);
		persistedThrough("6-0");
		insertCoupons(giveaway, 5);

		assertThat(drawService.draw(giveaway)).isEqualTo(Outcome.DRAWN);

		assertThat(database.queryForList("SELECT user_id FROM giveaway_entries WHERE giveaway_id = ? ORDER BY seq",
			Long.class, giveaway)).containsExactly(alice, bob, carol);
		var winners = database.queryForList("""
			SELECT w.user_id, w.win_rank, c.status AS coupon FROM giveaway_winners w
			JOIN coupons c ON c.winner_id = w.id WHERE w.giveaway_id = ? ORDER BY w.win_rank
			""", giveaway);
		assertThat(winners).hasSize(2).extracting(row -> row.get("win_rank")).containsExactly(1, 2);
		assertThat(winners).extracting(row -> (Long)row.get("user_id")).doesNotHaveDuplicates()
			.isSubsetOf(alice, bob, carol);
		assertThat(giveaway(giveaway)).containsEntry("status", "DRAWN").containsEntry("winner_count", 2);
		assertThat(database.queryForObject("SELECT count(*) FROM notifications WHERE event_id = ?", Integer.class,
			roomId)).isEqualTo(4);
		verify(events).drawn(roomId, giveaway, 2);
	}

	@Test
	void waitsUntilChatsArePersistedThroughTheCutoff() {
		long alice = insertUser();
		chat(alice);
		long giveaway = closedRandom(1, seq, "9-0");
		insertCoupons(giveaway, 1);
		persistedThrough("8-0");

		assertThat(drawService.draw(giveaway)).isEqualTo(Outcome.NOT_READY);
		assertThat(giveaway(giveaway)).containsEntry("status", "CLOSED");
		verify(events, never()).drawn(anyLong(), anyLong(), anyInt());
		assertThat(database.queryForObject("SELECT count(*) FROM giveaway_entries WHERE giveaway_id = ?",
			Integer.class, giveaway)).isZero();

		database.update("UPDATE room_cursor SET last_stream_id = '9-0' WHERE chat_room_id = ?", roomId);
		assertThat(drawService.draw(giveaway)).isEqualTo(Outcome.DRAWN);
		assertThat(giveaway(giveaway)).containsEntry("winner_count", 1);
	}

	@Test
	void finishesWithoutWinnersWhenNoCandidateOrNoCoupon() {
		long empty = closedRandom(3, 0, "0-0");
		insertCoupons(empty, 3);
		assertThat(drawService.draw(empty)).isEqualTo(Outcome.DRAWN);
		assertThat(giveaway(empty)).containsEntry("status", "DRAWN").containsEntry("winner_count", 0);

		chat(insertUser());
		long noStock = closedRandom(3, seq, "1-0");
		persistedThrough("1-0");
		assertThat(drawService.draw(noStock)).isEqualTo(Outcome.DRAWN);
		assertThat(giveaway(noStock)).containsEntry("status", "DRAWN").containsEntry("winner_count", 0);
	}

	@Test
	void keepsTheFirstResultAndSkipsGiveawaysThatAreNotClosed() {
		chat(insertUser());
		long giveaway = closedRandom(1, seq, "0-0");
		insertCoupons(giveaway, 1);
		assertThat(drawService.draw(giveaway)).isEqualTo(Outcome.DRAWN);
		var firstWinner = database.queryForObject("SELECT user_id FROM giveaway_winners WHERE giveaway_id = ?",
			Long.class, giveaway);

		assertThat(drawService.draw(giveaway)).isEqualTo(Outcome.ALREADY_DRAWN);
		verify(events, times(1)).drawn(anyLong(), anyLong(), anyInt());
		assertThat(database.queryForObject("SELECT user_id FROM giveaway_winners WHERE giveaway_id = ?", Long.class,
			giveaway)).isEqualTo(firstWinner);

		long open = database.queryForObject("""
			INSERT INTO giveaways (chat_room_id, type, prize_name, capacity, status)
			VALUES (?, 'RANDOM', '응모 중', 1, 'OPEN') RETURNING id
			""", Long.class, roomId);
		assertThat(drawService.draw(open)).isEqualTo(Outcome.SKIPPED);
	}

	private long closedRandom(int capacity, int cutoffSeq, String cutoffStreamId) {
		return database.queryForObject("""
			INSERT INTO giveaways (chat_room_id, type, prize_name, capacity, status, cutoff_seq, cutoff_stream_id,
				ended_at)
			VALUES (?, 'RANDOM', '랜덤', ?, 'CLOSED', ?, ?, now()) RETURNING id
			""", Long.class, roomId, capacity, cutoffSeq, cutoffStreamId);
	}

	private void persistedThrough(String streamId) {
		database.update("""
			INSERT INTO room_cursor (chat_room_id, last_stream_id) VALUES (?, ?)
			ON CONFLICT (chat_room_id) DO UPDATE SET last_stream_id = EXCLUDED.last_stream_id
			""", roomId, streamId);
	}

	private void chat(long userId) {
		seq++;
		database.update("""
			INSERT INTO chat_messages (chat_room_id, chat_seq, user_id, content, client_msg_id, received_at)
			VALUES (?, ?, ?, '참여', ?, now())
			""", roomId, seq, userId, UUID.randomUUID().toString());
	}

	private void insertCoupons(long giveaway, int count) {
		for (int i = 0; i < count; i++) {
			database.update("INSERT INTO coupons (giveaway_id, code, image_key) VALUES (?, ?, 'image')", giveaway,
				(UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", ""));
		}
	}

	private Map<String, Object> giveaway(long giveaway) {
		return database.queryForMap("SELECT status, winner_count FROM giveaways WHERE id = ?", giveaway);
	}

	private long insertUser() {
		long id = database.queryForObject("""
			INSERT INTO users (provider, provider_subject, nickname) VALUES ('google', ?, '사용자') RETURNING id
			""", Long.class, "draw-" + System.nanoTime());
		users.add(id);
		return id;
	}
}
