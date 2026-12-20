package com.team12.platform.giveaway.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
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
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import com.team12.platform.chat.lua.ChatKeys;
import com.team12.platform.giveaway.event.GiveawayEvents;

/**
 * Redis 장애 뒤 경품 복구(OPS-02, SPEC 10.1 7·8단계, 16.12)를 실제 PostgreSQL·Redis로 검증한다.
 */
@ActiveProfiles("redis-recovery")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
	"spring.flyway.enabled=true", "spring.data.redis.database=12", "qkok.redis-recovery.runner.enabled=false"
})
class GiveawayRecoveryServiceDatabaseTest {
	@Autowired
	private GiveawayRecoveryService recovery;

	@Autowired
	private JdbcTemplate database;

	@Autowired
	private StringRedisTemplate redis;

	@MockitoSpyBean
	private GiveawayEvents events;

	private final List<Long> users = new ArrayList<>();
	private long hostId;
	private long roomId;

	@BeforeEach
	void setUp() {
		hostId = insertUser();
		roomId = database.queryForObject("""
			INSERT INTO chat_rooms (host_id, title, join_code, status, started_at) VALUES (?, '행사', ?, 'LIVE', now())
			RETURNING id
			""", Long.class, hostId, "G" + System.nanoTime());
		// 대체 경품은 채팅 접수를 멈춘 상태에서만 만든다(복구 절차 pause-room).
		redis.opsForValue().set(ChatKeys.paused(roomId), "1");
	}

	@AfterEach
	void cleanUp() {
		redis.delete(List.of(ChatKeys.chat(roomId), ChatKeys.paused(roomId)));
		String giveaways = "SELECT id FROM giveaways WHERE chat_room_id = " + roomId;
		database.update("DELETE FROM coupons WHERE giveaway_id IN (" + giveaways + ")");
		database.update("DELETE FROM giveaway_winners WHERE giveaway_id IN (" + giveaways + ")");
		database.update("UPDATE giveaways SET replaces_giveaway_id = NULL, lineage_id = NULL WHERE chat_room_id = ?",
			roomId);
		database.update("DELETE FROM giveaways WHERE chat_room_id = ?", roomId);
		database.update("DELETE FROM room_cursor WHERE chat_room_id = ?", roomId);
		database.update("DELETE FROM chat_rooms WHERE id = ?", roomId);
		users.forEach(id -> database.update("DELETE FROM users WHERE id = ?", id));
	}

	@Test
	void reopensAClosedRandomBeforeTheDrawAndClearsTheCutoff() {
		long random = database.queryForObject("""
			INSERT INTO giveaways (chat_room_id, type, prize_name, capacity, status, cutoff_seq, cutoff_stream_id,
				ended_at)
			VALUES (?, 'RANDOM', '케이크', 1, 'CLOSED', 7, '100-0', now()) RETURNING id
			""", Long.class, roomId);

		var reopened = recovery.reopenRandom(random);

		assertThat(reopened).isEqualTo(new GiveawayRecoveryService.ReopenedRandom(random, "CLOSED", 7L, "OPEN"));
		assertThat(database.queryForMap("""
			SELECT status, cutoff_seq, cutoff_stream_id, ended_at FROM giveaways WHERE id = ?
			""", random)).containsEntry("status", "OPEN").containsEntry("cutoff_seq", null)
			.containsEntry("cutoff_stream_id", null).containsEntry("ended_at", null);
		assertThat(recovery.reopenRandom(random).before()).isEqualTo("OPEN");
		verify(events, times(1)).reopened(roomId, random);
	}

	@Test
	void keepsDrawnResultsAndRefusesOtherTargets() {
		long drawn = database.queryForObject("""
			INSERT INTO giveaways (chat_room_id, type, prize_name, capacity, winner_count, status, cutoff_seq)
			VALUES (?, 'RANDOM', '케이크', 1, 0, 'DRAWN', 3) RETURNING id
			""", Long.class, roomId);
		long firstCome = openFirstCome(3);

		assertThatThrownBy(() -> recovery.reopenRandom(drawn)).isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> recovery.reopenRandom(firstCome)).isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> recovery.reopenRandom(Long.MAX_VALUE)).isInstanceOf(IllegalArgumentException.class);
		database.update("UPDATE chat_rooms SET status = 'ENDED', ended_at = now() WHERE id = ?", roomId);
		assertThatThrownBy(() -> recovery.replaceFirstCome(firstCome)).isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("LIVE");
		assertThat(database.queryForObject("SELECT status FROM giveaways WHERE id = ?", String.class, drawn))
			.isEqualTo("DRAWN");
		verify(events, never()).reopened(anyLong(), anyLong());
	}

	@Test
	void replacesAnOpenFirstComeWithTheRemainingSeatsAndMovesOnlyValidUnassignedCoupons() {
		long original = openFirstCome(3);
		long winner = insertUser();
		long winnerId = database.queryForObject("""
			INSERT INTO giveaway_winners (giveaway_id, user_id, win_rank, status) VALUES (?, ?, 1, 'ASSIGNED')
			RETURNING id
			""", Long.class, original, winner);
		database.update("UPDATE giveaways SET winner_count = 1 WHERE id = ?", original);
		long assigned = insertCoupon(original, "'ASSIGNED'", winnerId, "NULL");
		long expired = insertCoupon(original, "'AVAILABLE'", null, "now() - interval '1 day'");
		long valid1 = insertCoupon(original, "'AVAILABLE'", null, "NULL");
		long valid2 = insertCoupon(original, "'AVAILABLE'", null, "now() + interval '1 day'");
		persistedThroughStreamEnd();

		var replacement = recovery.replaceFirstCome(original);

		assertThat(replacement.originalBefore()).isEqualTo("OPEN");
		assertThat(replacement.created()).isTrue();
		assertThat(replacement.capacity()).isEqualTo(2);
		assertThat(replacement.movedCoupons()).isEqualTo(2);
		assertThat(replacement.availableCoupons()).isEqualTo(2);
		long replacementId = replacement.replacementId();
		assertThat(database.queryForMap("""
			SELECT status, type, prize_name, capacity, replaces_giveaway_id, lineage_id, opens_at
			FROM giveaways WHERE id = ?
			""", replacementId)).containsEntry("status", "SCHEDULED").containsEntry("type", "FIRST_COME")
			.containsEntry("prize_name", "커피").containsEntry("capacity", 2).containsEntry("replaces_giveaway_id",
				original)
			.containsEntry("lineage_id", original).containsEntry("opens_at", null);
		assertThat(database.queryForMap("SELECT status, winner_count FROM giveaways WHERE id = ?", original))
			.isEqualTo(Map.of("status", "CLOSED", "winner_count", 1));
		assertThat(couponGiveaways(assigned, expired, valid1, valid2)).containsExactly(original, original,
			replacementId, replacementId);
		verify(events).closed(roomId, original, 1);
		verify(events).announced(roomId, replacementId, "FIRST_COME", "커피", 2, "SCHEDULED");

		// 다시 실행해도 같은 대체 경품을 쓰고 더 옮길 쿠폰이 없다.
		var again = recovery.replaceFirstCome(original);
		assertThat(again.replacementId()).isEqualTo(replacementId);
		assertThat(again.created()).isFalse();
		assertThat(again.movedCoupons()).isZero();
		assertThat(database.queryForObject("SELECT count(*) FROM giveaways WHERE chat_room_id = ?", Integer.class,
			roomId)).isEqualTo(2);
		verify(events, times(1)).announced(anyLong(), anyLong(), anyString(), anyString(), anyInt(), anyString());
	}

	@Test
	void replacingAReplacementKeepsTheOriginalLineage() {
		long original = openFirstCome(3);
		insertCoupon(original, "'AVAILABLE'", null, "NULL");
		persistedThroughStreamEnd();
		long first = recovery.replaceFirstCome(original).replacementId();
		database.update("UPDATE giveaways SET status = 'OPEN', opens_at = now(), opens_seq = 0 WHERE id = ?", first);

		long second = recovery.replaceFirstCome(first).replacementId();

		assertThat(database.queryForMap("SELECT replaces_giveaway_id, lineage_id FROM giveaways WHERE id = ?", second))
			.isEqualTo(Map.of("replaces_giveaway_id", first, "lineage_id", original));
	}

	@Test
	void onlyClosesWhenNoSeatIsLeftAndWaitsForThePersister() {
		long full = openFirstCome(1);
		database.update("UPDATE giveaways SET winner_count = 1 WHERE id = ?", full);
		String tail = redis.opsForStream().add(StreamRecords.string(Map.of("seq", "1")).withStreamKey(ChatKeys.chat(
			roomId))).getValue();

		assertThatThrownBy(() -> recovery.replaceFirstCome(full)).isInstanceOf(IllegalStateException.class)
			.hasMessageContaining(tail);
		assertThat(database.queryForObject("SELECT status FROM giveaways WHERE id = ?", String.class, full))
			.isEqualTo("OPEN");

		database.update("INSERT INTO room_cursor (chat_room_id, last_stream_id, last_chat_seq) VALUES (?, ?, 1)",
			roomId, tail);
		var closedOnly = recovery.replaceFirstCome(full);

		assertThat(closedOnly.replacementId()).isNull();
		assertThat(closedOnly.originalAfter()).isEqualTo("CLOSED");
		assertThat(database.queryForObject("SELECT count(*) FROM giveaways WHERE chat_room_id = ?", Integer.class,
			roomId)).isOne();
	}

	@Test
	void refusesToReplaceWhileChatsAreStillAccepted() {
		long original = openFirstCome(3);
		insertCoupon(original, "'AVAILABLE'", null, "NULL");
		persistedThroughStreamEnd();
		redis.delete(ChatKeys.paused(roomId));

		assertThatThrownBy(() -> recovery.replaceFirstCome(original)).isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("pause-room");

		assertThat(database.queryForObject("SELECT status FROM giveaways WHERE id = ?", String.class, original))
			.isEqualTo("OPEN");
		assertThat(database.queryForObject("SELECT count(*) FROM giveaways WHERE chat_room_id = ?", Integer.class,
			roomId)).isOne();
		verify(events, never()).closed(anyLong(), anyLong(), anyInt());
	}

	@Test
	void refusesFirstComeThatHasNotStarted() {
		long scheduled = database.queryForObject("""
			INSERT INTO giveaways (chat_room_id, type, prize_name, capacity, status)
			VALUES (?, 'FIRST_COME', '커피', 3, 'SCHEDULED') RETURNING id
			""", Long.class, roomId);

		assertThatThrownBy(() -> recovery.replaceFirstCome(scheduled)).isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("SCHEDULED");
	}

	private long openFirstCome(int capacity) {
		return database.queryForObject("""
			INSERT INTO giveaways (chat_room_id, type, prize_name, capacity, status, opens_at, opens_seq)
			VALUES (?, 'FIRST_COME', '커피', ?, 'OPEN', now() - interval '1 minute', 0) RETURNING id
			""", Long.class, roomId, capacity);
	}

	private long insertCoupon(long giveaway, String status, Long winnerId, String expiresAt) {
		return database.queryForObject("""
			INSERT INTO coupons (giveaway_id, winner_id, code, image_key, status, assigned_at, expires_at)
			VALUES (?, ?, ?, 'image', %s, %s, %s) RETURNING id
			""".formatted(status, winnerId == null ? "NULL" : "now()", expiresAt), Long.class, giveaway, winnerId,
			(UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", ""));
	}

	private List<Long> couponGiveaways(long... couponIds) {
		var result = new ArrayList<Long>();
		for (long id : couponIds) {
			result.add(database.queryForObject("SELECT giveaway_id FROM coupons WHERE id = ?", Long.class, id));
		}
		return result;
	}

	/** Stream이 비어 있으면 Persister가 따라잡은 것으로 본다. */
	private void persistedThroughStreamEnd() {
		redis.delete(ChatKeys.chat(roomId));
	}

	private long insertUser() {
		long id = database.queryForObject("""
			INSERT INTO users (provider, provider_subject, nickname) VALUES ('google', ?, '사용자') RETURNING id
			""", Long.class, "giveaway-recovery-" + System.nanoTime());
		users.add(id);
		return id;
	}
}
