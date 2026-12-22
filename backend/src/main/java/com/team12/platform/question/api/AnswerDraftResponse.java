package com.team12.platform.question.api;

import java.time.Instant;

import org.jspecify.annotations.Nullable;

import com.team12.platform.question.draft.AnswerDraftService.AnswerDraft;

/** {@code saved=false}면 초안은 만들어졌지만 기록 저장에 실패해 {@code draftId}가 없다. 다시 요청할 필요는 없다. */
record AnswerDraftResponse(@Nullable Long draftId, String draft, boolean saved, Instant createdAt) {
	static AnswerDraftResponse from(AnswerDraft draft) {
		return new AnswerDraftResponse(draft.draftId(), draft.draft(), draft.saved(), draft.createdAt());
	}
}
