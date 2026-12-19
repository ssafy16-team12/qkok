package com.team12.platform.question.api;

import java.time.OffsetDateTime;

import com.team12.platform.question.repository.UnassignedQuestionRepository.Item;

record UnassignedQuestionResponse(long questionId, String text, String stage, OffsetDateTime askedAt) {
	static UnassignedQuestionResponse from(Item item) {
		return new UnassignedQuestionResponse(item.questionId(), item.text(), item.stage(), item.askedAt());
	}
}
