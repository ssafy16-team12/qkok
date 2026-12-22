package com.team12.platform.question.draft;

import java.time.LocalDateTime;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** MySQL {@code ai_answer_drafts}에 넣을 한 행. id는 MyBatis가 INSERT 뒤 채운다. */
@Getter
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class AnswerDraftRow {
	private final long eventId;
	private final long groupId;
	private final long hostUserId;
	private final String instruction;
	private final String draft;
	private final String model;
	private final int latencyMs;
	private final LocalDateTime createdAt;
	private Long id;

	void setId(Long id) {
		this.id = id;
	}
}
