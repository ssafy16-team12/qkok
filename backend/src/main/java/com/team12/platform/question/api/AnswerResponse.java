package com.team12.platform.question.api;

import java.time.OffsetDateTime;

import org.jspecify.annotations.Nullable;

import com.team12.platform.question.repository.AnswerRepository.Answer;

record AnswerResponse(long groupId, String status, OffsetDateTime startedAt,
	@Nullable OffsetDateTime endedAt) {
	static AnswerResponse from(long groupId, Answer answer) {
		return new AnswerResponse(groupId, answer.status(), answer.startedAt(), answer.endedAt());
	}
}
