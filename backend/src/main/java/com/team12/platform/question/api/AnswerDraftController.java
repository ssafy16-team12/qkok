package com.team12.platform.question.api;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.team12.platform.common.security.JwtPrincipal;
import com.team12.platform.question.draft.AnswerDraftService;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@RestController
@Profile("api")
@ConditionalOnProperty(prefix = "qkok.auth.google", name = "enabled", havingValue = "true")
@ConditionalOnProperty(prefix = "qkok.answer-draft", name = "enabled", havingValue = "true")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class AnswerDraftController {
	private final AnswerDraftService drafts;

	@PostMapping("/api/question-groups/{id}/answer-drafts")
	AnswerDraftResponse create(
		@PathVariable("id")
		long groupId,
		@AuthenticationPrincipal
		JwtPrincipal principal,
		@RequestBody(required = false)
		@Nullable
		AnswerDraftRequest request) {
		return AnswerDraftResponse.from(
			drafts.draft(groupId, principal.userId(), request == null ? null : request.instruction()));
	}
}
