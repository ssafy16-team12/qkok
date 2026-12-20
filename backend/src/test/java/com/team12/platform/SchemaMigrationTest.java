package com.team12.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@ActiveProfiles("api")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = "FLYWAY_ENABLED=true")
@Transactional
class SchemaMigrationTest {
	@Autowired
	private Flyway flyway;

	@Autowired
	private JdbcTemplate database;

	private long hostId;
	private long userId;
	private long roomId;

	@BeforeEach
	void setUp() {
		hostId = insertUser("host");
		userId = insertUser("user");
		roomId = database.queryForObject("""
			INSERT INTO chat_rooms (host_id, title, join_code)
			VALUES (?, '테스트 행사', ?) RETURNING id
			""", Long.class, hostId, "CODE-" + System.nanoTime());
	}

	@Test
	void flywayAppliesCoreSchema() {
		assertThat(
			database.queryForObject("SELECT embedding_profile FROM chat_rooms WHERE id = ?", String.class, roomId))
			.isEqualTo("oai-te3l-1536-sym-v1");
		assertThat(flyway.info().applied())
			.anyMatch(migration -> migration.getScript().equals("V2__create_core_schema.sql"))
			.anyMatch(migration -> migration.getScript().equals("V3__add_question_classification_claims.sql"))
			.anyMatch(migration -> migration.getScript().equals("V7__add_answer_notifications.sql"))
			.anyMatch(migration -> migration.getScript().equals("V8__finish_active_answers.sql"));

		var tables = database.queryForList("""
			SELECT table_name FROM information_schema.tables
			WHERE table_schema = current_schema() AND table_type = 'BASE TABLE'
			""", String.class);
		assertThat(tables).contains("users", "chat_rooms", "chat_room_participants", "chat_messages",
			"question_groups", "questions", "giveaways", "giveaway_entries", "giveaway_winners", "coupons",
			"notifications");
	}

	@Test
	void roomHasNoEndBoundaryBeforeClosure() {
		assertThat(database.queryForObject("SELECT end_stream_id FROM chat_rooms WHERE id = ?", String.class, roomId))
			.isNull();
	}

	@Test
	void roomAllowsOnlyOnePreparedOrOpenFirstComeGiveaway() {
		insertGiveaway("FIRST_COME", "SCHEDULED");

		assertThatThrownBy(() -> insertGiveaway("FIRST_COME", "SCHEDULED"))
			.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void closedFirstComeAndRandomGiveawaysDoNotBlockNewFirstCome() {
		database.update("""
			INSERT INTO giveaways (chat_room_id, type, prize_name, capacity, status, opens_at)
			VALUES (?, 'FIRST_COME', '지난 경품', 1, 'CLOSED', now())
			""", roomId);
		insertGiveaway("RANDOM", "OPEN");
		insertGiveaway("RANDOM", "OPEN");

		assertThatCode(() -> insertGiveaway("FIRST_COME", "SCHEDULED")).doesNotThrowAnyException();
	}

	@Test
	void scheduledFirstComeCannotHaveOpenTime() {
		assertThatThrownBy(() -> database.update("""
			INSERT INTO giveaways (chat_room_id, type, prize_name, capacity, status, opens_at)
			VALUES (?, 'FIRST_COME', '경품', 1, 'SCHEDULED', now())
			""", roomId)).isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void firstComeGiveawayCannotHaveRandomCutoff() {
		long giveawayId = insertGiveaway("FIRST_COME", "SCHEDULED");

		assertThatThrownBy(() -> database.update(
			"UPDATE giveaways SET cutoff_seq = 10 WHERE id = ?", giveawayId))
			.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void winnerCountCannotExceedCapacity() {
		long giveawayId = insertGiveaway("RANDOM", "OPEN");

		assertThatThrownBy(() -> database.update("UPDATE giveaways SET winner_count = 3 WHERE id = ?", giveawayId))
			.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void sameUserCannotWinSameGiveawayTwice() {
		long giveawayId = insertGiveaway("RANDOM", "OPEN");
		insertWinner(giveawayId, userId, 1);

		assertThatThrownBy(() -> insertWinner(giveawayId, userId, 2))
			.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void winRankIsUniqueWithinGiveaway() {
		long giveawayId = insertGiveaway("RANDOM", "OPEN");
		insertWinner(giveawayId, userId, 1);

		assertThatThrownBy(() -> insertWinner(giveawayId, hostId, 1))
			.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void startedFirstComeRequiresOpenTime() {
		long giveawayId = insertGiveaway("FIRST_COME", "SCHEDULED");

		assertThatThrownBy(() -> database.update("UPDATE giveaways SET status = 'OPEN' WHERE id = ?", giveawayId))
			.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void retiredGiveawayStatusIsRejected() {
		assertThatThrownBy(() -> insertGiveaway("RANDOM", "PAUSED"))
			.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void winnerRequiresUser() {
		long giveawayId = insertGiveaway("RANDOM", "OPEN");

		assertThatThrownBy(() -> database.update("""
			INSERT INTO giveaway_winners (giveaway_id, win_rank, status) VALUES (?, 1, 'ASSIGNED')
			""", giveawayId)).isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void couponCannotBeAssignedToWinnerOfAnotherGiveaway() {
		long chickenId = insertGiveaway("RANDOM", "OPEN");
		long coffeeId = insertGiveaway("RANDOM", "OPEN");
		long chickenWinnerId = insertWinner(chickenId, userId, 1);
		long coffeeCouponId = insertCoupon(coffeeId, "a".repeat(64));

		assertThatThrownBy(() -> assignCoupon(coffeeCouponId, chickenWinnerId))
			.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void availableCouponRequiresImage() {
		long giveawayId = insertGiveaway("RANDOM", "OPEN");

		assertThatThrownBy(() -> database.update("""
			INSERT INTO coupons (giveaway_id, code) VALUES (?, ?)
			""", giveawayId, "a".repeat(64))).isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void assignedCouponImageCanBeClearedAfterRetention() {
		long giveawayId = insertGiveaway("RANDOM", "OPEN");
		long winnerId = insertWinner(giveawayId, userId, 1);
		long couponId = insertCoupon(giveawayId, "a".repeat(64));
		assignCoupon(couponId, winnerId);

		assertThatCode(() -> database.update("UPDATE coupons SET image_key = NULL WHERE id = ?", couponId))
			.doesNotThrowAnyException();
	}

	@Test
	void claimedWinnerRequiresClaimTime() {
		long giveawayId = insertGiveaway("RANDOM", "OPEN");
		long winnerId = insertWinner(giveawayId, userId, 1);

		assertThatThrownBy(() -> database.update(
			"UPDATE giveaway_winners SET status = 'CLAIMED' WHERE id = ?", winnerId))
			.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void couponCodeHashIsUnique() {
		long giveawayId = insertGiveaway("RANDOM", "OPEN");
		insertCoupon(giveawayId, "a".repeat(64));

		assertThatThrownBy(() -> insertCoupon(giveawayId, "a".repeat(64)))
			.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void winnerCannotHoldTwoCoupons() {
		long giveawayId = insertGiveaway("RANDOM", "OPEN");
		long winnerId = insertWinner(giveawayId, userId, 1);
		long first = insertCoupon(giveawayId, "a".repeat(64));
		long second = insertCoupon(giveawayId, "b".repeat(64));
		assignCoupon(first, winnerId);

		assertThatThrownBy(() -> assignCoupon(second, winnerId))
			.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void assignedCouponRequiresWinner() {
		long giveawayId = insertGiveaway("RANDOM", "OPEN");
		long couponId = insertCoupon(giveawayId, "a".repeat(64));

		assertThatThrownBy(() -> database.update(
			"UPDATE coupons SET status = 'ASSIGNED', assigned_at = now() WHERE id = ?", couponId))
			.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void resentChatWithSameClientMessageIdIsRejected() {
		insertChat(1, "client-1");

		assertThatThrownBy(() -> insertChat(2, "client-1"))
			.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void chatSequenceStartsFromOne() {
		assertThatThrownBy(() -> insertChat(0, "client-1"))
			.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void chatSequenceIsUniqueWithinRoom() {
		insertChat(1, "client-1");

		assertThatThrownBy(() -> insertChat(1, "client-2"))
			.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void winNotificationForSameWinnerIsStoredOnce() {
		insertNotification("WON", 10L);

		assertThatThrownBy(() -> insertNotification("WON", 10L))
			.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void answerStartedNotificationIsUniquePerAskerAndGroup() {
		insertNotification("ANSWER_STARTED", 20L);

		insertNotification("ANSWER_STARTED", 21L);
		assertThatThrownBy(() -> insertNotification("ANSWER_STARTED", 20L))
			.isInstanceOf(DataIntegrityViolationException.class);
	}

	private long insertUser(String subject) {
		return database.queryForObject("""
			INSERT INTO users (provider, provider_subject, nickname)
			VALUES ('google', ?, ?) RETURNING id
			""", Long.class, subject + "-" + System.nanoTime(), subject);
	}

	private long insertGiveaway(String type, String status) {
		return database.queryForObject("""
			INSERT INTO giveaways (chat_room_id, type, prize_name, capacity, status)
			VALUES (?, ?, '경품', 2, ?) RETURNING id
			""", Long.class, roomId, type, status);
	}

	private long insertWinner(long giveawayId, long winnerUserId, int rank) {
		return database.queryForObject("""
			INSERT INTO giveaway_winners (giveaway_id, user_id, win_rank, status)
			VALUES (?, ?, ?, 'ASSIGNED') RETURNING id
			""", Long.class, giveawayId, winnerUserId, rank);
	}

	private long insertCoupon(long giveawayId, String codeHash) {
		return database.queryForObject("""
			INSERT INTO coupons (giveaway_id, code, image_key)
			VALUES (?, ?, gen_random_uuid()::text) RETURNING id
			""", Long.class, giveawayId, codeHash);
	}

	private void assignCoupon(long couponId, long winnerId) {
		database.update("""
			UPDATE coupons SET status = 'ASSIGNED', winner_id = ?, assigned_at = now() WHERE id = ?
			""", winnerId, couponId);
	}

	private void insertChat(long seq, String clientMsgId) {
		database.update("""
			INSERT INTO chat_messages (chat_room_id, chat_seq, user_id, content, client_msg_id, received_at)
			VALUES (?, ?, ?, '안녕하세요', ?, now())
			""", roomId, seq, userId, clientMsgId);
	}

	private void insertNotification(String type, long refId) {
		database.update("""
			INSERT INTO notifications (user_id, event_id, type, ref_id)
			VALUES (?, ?, ?, ?)
			""", userId, roomId, type, refId);
	}
}
