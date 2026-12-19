package com.team12.platform.question.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import com.team12.platform.common.exception.ApiException;
import com.team12.platform.question.repository.UnassignedQuestionRepository.Item;

@ActiveProfiles("api")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = "FLYWAY_ENABLED=true")
@Transactional
class UnassignedQuestionDatabaseTest {
	@Autowired
	private JdbcTemplate database;

	@Autowired
	private UnassignedQuestionService questions;

	private int sequence;

	private long user(String subject) {
		return database.queryForObject("""
			INSERT INTO users (provider, provider_subject, nickname) VALUES ('google', ?, '사용자') RETURNING id
			""", Long.class, subject);
	}

	private long event(long host, String code) {
		return database.queryForObject("""
			INSERT INTO chat_rooms (host_id, title, join_code) VALUES (?, '행사', ?) RETURNING id
			""", Long.class, host, code);
	}

	private long question(long room, long author, String stage) {
		int seq = ++sequence;
		long message = database.queryForObject("""
			INSERT INTO chat_messages (chat_room_id, chat_seq, user_id, content, client_msg_id, received_at)
			VALUES (?, ?, ?, ?, ?, CURRENT_TIMESTAMP) RETURNING id
			""", Long.class, room, seq, author, "질문 " + seq, "msg-" + seq);
		return database.queryForObject("""
			INSERT INTO questions (chat_room_id, chat_message_id, user_id, status, stage)
			VALUES (?, ?, ?, 'AUTO', ?) RETURNING id
			""", Long.class, room, message, author, stage);
	}

	@Test
	void separatesRetriesFromFreshCandidatesAndEmbeddingWork() {
		long host = user("qa89-host");
		long author = user("qa89-author");
		long room = event(host, "QA89HOST");
		long failed = question(room, author, "UNVERIFIED");
		question(room, author, "CANDIDATE");
		long retry = candidate(room, author, "TRANSIENT");
		long invalidResponse = candidate(room, author, "RESPONSE_FORMAT");
		candidate(room, author, "LEASE_EXPIRED");
		long pending = question(room, author, "PENDING_EMBED");
		long embeddingFailure = question(room, author, "FAILED");
		question(room, author, "REJECTED");
		question(room, author, "GROUPED");
		question(event(host, "QA89OTHER"), author, "FAILED");

		var unverified = questions.unverified(room, host);
		assertThat(unverified).extracting(Item::questionId).containsExactly(invalidResponse, retry, failed);
		assertThat(unverified).extracting(Item::stage).containsExactly("CANDIDATE", "CANDIDATE", "UNVERIFIED");
		assertThat(unverified.getLast().text()).isEqualTo("질문 1");
		assertThat(unverified.getLast().askedAt()).isNotNull();
		assertThat(questions.ungrouped(room, host)).extracting(Item::questionId)
			.containsExactly(embeddingFailure, pending);
	}

	@Test
	void suppressesDeletedExcludedAndMismatchedMessages() {
		long host = user("qa89-filter");
		long room = event(host, "QA89HIDE");
		long hidden = question(room, host, "UNVERIFIED");
		database.update("UPDATE questions SET status = 'EXCLUDED' WHERE id = ?", hidden);
		long deleted = question(room, host, "FAILED");
		database.update("""
			UPDATE chat_messages SET deleted_at = now() WHERE id = (SELECT chat_message_id FROM questions WHERE id = ?)
			""", deleted);
		long wrongEvent = question(event(host, "QA89WRONG"), host, "PENDING_EMBED");
		database.update("UPDATE questions SET chat_room_id = ? WHERE id = ?", room, wrongEvent);
		assertThat(questions.unverified(room, host)).isEmpty();
		assertThat(questions.ungrouped(room, host)).isEmpty();
	}

	@Test
	void deniesParticipantsAndOtherHostsAndReturnsNotFoundForMissingEvents() {
		long host = user("qa89-owner");
		long participant = user("qa89-visitor");
		long room = event(host, "QA89OWN");
		event(participant, "QA89THEIRS");
		database.update("INSERT INTO chat_room_participants (chat_room_id, user_id) VALUES (?, ?)", room, participant);
		question(room, participant, "UNVERIFIED");
		question(room, participant, "FAILED");
		assertThatThrownBy(() -> questions.unverified(room, participant))
			.isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.status()).isEqualTo(HttpStatus.FORBIDDEN));
		assertThatThrownBy(() -> questions.ungrouped(room, participant))
			.isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.status()).isEqualTo(HttpStatus.FORBIDDEN));
		assertThatThrownBy(() -> questions.ungrouped(Long.MAX_VALUE, host))
			.isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.status()).isEqualTo(HttpStatus.NOT_FOUND));
	}

	private long candidate(long room, long author, String error) {
		long id = question(room, author, "CANDIDATE");
		database.update("UPDATE questions SET last_error_code = ?, attempts = 1 WHERE id = ?", error, id);
		return id;
	}
}
