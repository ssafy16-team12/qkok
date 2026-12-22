package com.team12.platform.question.draft;

import java.util.Optional;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/** 초안 맥락을 PostgreSQL에서 잠금 없이 읽는다. 답변 상태 변경용 잠금 조회(AnswerRepository)와 분리한다. */
@Repository
@Profile("api")
@ConditionalOnProperty(prefix = "qkok.answer-draft", name = "enabled", havingValue = "true")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class AnswerDraftContextRepository {
	private final JdbcClient jdbc;

	Optional<AnswerDraftContext> find(long groupId) {
		return jdbc.sql("""
			SELECT g.id AS group_id, r.id AS event_id, r.host_id, r.title, r.status AS event_status,
				g.status AS group_status, g.representative_text
			FROM question_groups g JOIN chat_rooms r ON r.id = g.chat_room_id
			WHERE g.id = :groupId
			""")
			.param("groupId", groupId)
			.query(AnswerDraftContext.class).optional();
	}

	record AnswerDraftContext(long groupId, long eventId, long hostId, String title, String eventStatus,
		String groupStatus, String representativeText) {
	}
}
