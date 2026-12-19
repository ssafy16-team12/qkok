package com.team12.platform.question.api;

import java.time.OffsetDateTime;

import org.jspecify.annotations.Nullable;

import com.team12.platform.question.repository.AnswerSessionRepository.Session;

record AnswerSessionResponse(long groupId, long answerSessionId, String status, OffsetDateTime startedAt,
	@Nullable OffsetDateTime endedAt) {
	static AnswerSessionResponse from(long groupId, Session session) {
		return new AnswerSessionResponse(groupId, session.id(), session.endedAt() == null ? "ANSWERING" : "ANSWERED",
			session.startedAt(), session.endedAt());
	}
}
