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
import com.team12.platform.question.repository.MyQuestionRepository.Item;

@ActiveProfiles("api")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = "FLYWAY_ENABLED=true")
@Transactional
class MyQuestionDatabaseTest {
	@Autowired
	private JdbcTemplate database;

	@Autowired
	private MyQuestionService questions;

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
	void returnsOnlyMyConfirmedQuestionsAndReadsCurrentStatusAfterLatePlacement() {
		long host = user("qa90-host");
		long member = user("qa90-member");
		long room = event(host, "QA90ROOM");
		join(room, member);
		long group = group(room, "ANSWERING");
		long pending = question(room, member, "PENDING_EMBED");
		long failed = question(room, member, "FAILED");
		assign(question(room, host, "GROUPED"), group);
		question(room, member, "CANDIDATE");
		question(room, member, "UNVERIFIED");
		question(room, member, "REJECTED");
		long other = event(host, "QA90OTHER");
		join(other, member);
		question(other, member, "FAILED");

		var before = questions.list(room, member);
		assertThat(before).extracting(Item::questionId).containsExactly(failed, pending);
		assertThat(before).allSatisfy(item -> {
			assertThat(item.askedAt()).isNotNull();
			assertThat(item.groupId()).isNull();
			assertThat(item.representativeText()).isNull();
			assertThat(item.groupStatus()).isNull();
		});

		assign(pending, group);
		var placed = questions.list(room, member);
		assertThat(placed).extracting(Item::questionId).containsExactly(failed, pending);
		assertThat(placed.getLast().text()).isEqualTo("질문 1");
		assertThat(placed.getLast().groupId()).isEqualTo(group);
		assertThat(placed.getLast().representativeText()).isEqualTo("대표 질문");
		assertThat(placed.getLast().groupStatus()).isEqualTo("ANSWERING");
		database.update("UPDATE question_groups SET status = 'ANSWERED' WHERE id = ?", group);
		database.update("UPDATE chat_rooms SET status = 'ENDED' WHERE id = ?", room);
		assertThat(questions.list(room, member).getLast().groupStatus()).isEqualTo("ANSWERED");
	}

	@Test
	void rejectsNonMembersAndDistinguishesAnEmptyHistoryFromAMissingEvent() {
		long host = user("qa90-owner");
		long room = event(host, "QA90JOIN");
		long stranger = user("qa90-stranger");
		join(room, host);
		assertThat(questions.list(room, host)).isEmpty();
		question(room, stranger, "FAILED");
		assertThatThrownBy(() -> questions.list(room, stranger))
			.isInstanceOfSatisfying(ApiException.class, ex -> {
				assertThat(ex.status()).isEqualTo(HttpStatus.FORBIDDEN);
				assertThat(ex.code()).isEqualTo("NOT_JOINED");
			});
		assertThatThrownBy(() -> questions.list(Long.MAX_VALUE, host))
			.isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.status()).isEqualTo(HttpStatus.NOT_FOUND));
	}

	@Test
	void hidesDeletedExcludedAndCrossEventOrCrossAuthorReferences() {
		long owner = user("qa90-own");
		long room = event(owner, "QA90ONE");
		join(room, owner);
		long open = question(room, owner, "GROUPED");
		assign(open, group(room, "OPEN"));
		assign(question(room, owner, "GROUPED"), group(event(owner, "QA90TWO"), "OPEN"));
		assign(question(room, owner, "GROUPED"), group(room, "EXCLUDED"));
		long excluded = question(room, owner, "FAILED");
		database.update("UPDATE questions SET status = 'EXCLUDED' WHERE id = ?", excluded);
		long deleted = question(room, owner, "PENDING_EMBED");
		database.update("""
			UPDATE chat_messages SET deleted_at = now() WHERE id = (SELECT chat_message_id FROM questions WHERE id = ?)
			""", deleted);
		long wrongAuthor = question(room, user("qa90-other"), "FAILED");
		database.update("UPDATE questions SET user_id = ? WHERE id = ?", owner, wrongAuthor);
		assertThat(questions.list(room, owner)).extracting(Item::questionId).containsExactly(open);
	}

	private void join(long room, long author) {
		database.update("INSERT INTO chat_room_participants (chat_room_id, user_id) VALUES (?, ?)", room, author);
	}

	private long group(long room, String status) {
		return database.queryForObject("""
			INSERT INTO question_groups (chat_room_id, representative_text, status)
			VALUES (?, '대표 질문', ?) RETURNING id
			""", Long.class, room, status);
	}

	private void assign(long id, long group) {
		database.update("UPDATE questions SET group_id = ?, stage = 'GROUPED' WHERE id = ?", group, id);
	}
}
