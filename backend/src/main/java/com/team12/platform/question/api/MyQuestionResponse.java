package com.team12.platform.question.api;

import java.time.OffsetDateTime;

import org.jspecify.annotations.Nullable;

import com.team12.platform.question.repository.MyQuestionRepository.Item;

record MyQuestionResponse(long questionId, String text, @Nullable Long groupId, @Nullable String representativeText,
	@Nullable String groupStatus, OffsetDateTime askedAt) {
	static MyQuestionResponse from(Item item) {
		return new MyQuestionResponse(item.questionId(), item.text(), item.groupId(), item.representativeText(),
			item.groupStatus(), item.askedAt());
	}
}
