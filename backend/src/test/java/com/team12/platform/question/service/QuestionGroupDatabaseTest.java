package com.team12.platform.question.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import com.team12.platform.common.exception.ApiException;
import com.team12.platform.question.repository.QuestionGroupRepository.QuestionGroup;

@ActiveProfiles("api")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = "FLYWAY_ENABLED=true")
@Transactional
class QuestionGroupDatabaseTest {
	private static final List<String> ACTIVE_STATUSES = List.of("OPEN", "ANSWERING");

	@Autowired
	private JdbcTemplate database;

	@Autowired
	private QuestionGroupService groups;

	@Test
	void sortsGroupsFromTheRequestedEventAndCountsOnlyItsIncludedQuestions() {
		long host = insertUser("qa74-host");
		long participant = insertUser("qa74-participant");
		long event = insertEvent(host, "QA74GROUPS");
		long otherEvent = insertEvent(host, "QA74OTHER");
		long smaller = insertGroup(event, "작은 묶음", "OPEN", 1);
		long first = insertGroup(event, "첫 묶음", "ANSWERING", 2);
		long second = insertGroup(event, "두 번째 묶음", "OPEN", 2);
		insertGroup(event, "완료 묶음", "ANSWERED", 5);
		insertGroup(otherEvent, "다른 행사 묶음", "OPEN", 9);
		insertQuestion(event, first, participant, 1, "AUTO");
		insertQuestion(event, first, participant, 2, "HOST_EDITED");
		insertQuestion(event, first, host, 3, "AUTO");
		insertQuestion(event, first, participant, 4, "EXCLUDED");
		insertQuestion(otherEvent, first, participant, 1, "AUTO");

		assertThat(groups.listForHost(event, host, ACTIVE_STATUSES)).containsExactly(
			new QuestionGroup(first, "첫 묶음", 2, "ANSWERING", 3),
			new QuestionGroup(second, "두 번째 묶음", 2, "OPEN", 0),
			new QuestionGroup(smaller, "작은 묶음", 1, "OPEN", 0));
	}

	@Test
	void selectsRequestedStatusesAndReturnsAnEmptyListWithoutMatches() {
		long host = insertUser("qa74-filter-host");
		long event = insertEvent(host, "QA74FILTER");
		long open = insertGroup(event, "열린 묶음", "OPEN", 2);
		long answered = insertGroup(event, "완료 묶음", "ANSWERED", 1);
		insertGroup(event, "답변 중 묶음", "ANSWERING", 4);

		assertThat(groups.listForHost(event, host, List.of("OPEN", "ANSWERED")))
			.extracting(QuestionGroup::groupId).containsExactly(open, answered);
		assertThat(groups.listForHost(event, host, List.of("ANSWERED")))
			.extracting(QuestionGroup::groupId).containsExactly(answered);
		assertThat(groups.listForHost(event, host, List.of("EXCLUDED"))).isEmpty();
	}

	@Test
	void rejectsParticipantsAndOtherHostsAndDistinguishesMissingEvents() {
		long host = insertUser("qa74-owner");
		long participant = insertUser("qa74-visitor");
		long otherHost = insertUser("qa74-other-host");
		long event = insertEvent(host, "QA74OWNED");
		insertEvent(otherHost, "QA74FOREIGN");
		insertGroup(event, "호스트 전용 묶음", "OPEN", 1);
		database.update("INSERT INTO chat_room_participants (chat_room_id, user_id) VALUES (?, ?)", event, participant);

		assertThatThrownBy(() -> groups.listForHost(event, participant, ACTIVE_STATUSES))
			.isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.status()).isEqualTo(HttpStatus.FORBIDDEN));
		assertThatThrownBy(() -> groups.listForHost(event, otherHost, ACTIVE_STATUSES))
			.isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.status()).isEqualTo(HttpStatus.FORBIDDEN));
		assertThatThrownBy(() -> groups.listForHost(Long.MAX_VALUE, host, ACTIVE_STATUSES))
			.isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.status()).isEqualTo(HttpStatus.NOT_FOUND));
	}

	private long insertUser(String subject) {
		return database.queryForObject("""
			INSERT INTO users (provider, provider_subject, nickname) VALUES ('google', ?, '테스트 사용자') RETURNING id
			""", Long.class, subject);
	}

	private long insertEvent(long hostId, String joinCode) {
		return database.queryForObject("""
			INSERT INTO chat_rooms (host_id, title, join_code) VALUES (?, '테스트 행사', ?) RETURNING id
			""", Long.class, hostId, joinCode);
	}

	private long insertGroup(long eventId, String text, String status, int askerCount) {
		return database.queryForObject("""
			INSERT INTO question_groups (chat_room_id, representative_text, status, asker_count)
			VALUES (?, ?, ?, ?) RETURNING id
			""", Long.class, eventId, text, status, askerCount);
	}

	private void insertQuestion(long eventId, long groupId, long userId, int seq, String status) {
		long messageId = database.queryForObject("""
			INSERT INTO chat_messages (chat_room_id, chat_seq, user_id, content, client_msg_id, received_at)
			VALUES (?, ?, ?, '테스트 질문', ?, now()) RETURNING id
			""", Long.class, eventId, seq, userId, Integer.toString(seq));
		database.update("""
			INSERT INTO questions (chat_room_id, chat_message_id, group_id, user_id, status) VALUES (?, ?, ?, ?, ?)
			""", eventId, messageId, groupId, userId, status);
	}
}
