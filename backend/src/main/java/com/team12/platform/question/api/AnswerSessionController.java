package com.team12.platform.question.api;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import com.team12.platform.common.security.JwtPrincipal;
import com.team12.platform.question.answer.AnswerSessionService;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@RestController
@Profile("api")
@ConditionalOnProperty(prefix = "qkok.auth.google", name = "enabled", havingValue = "true")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class AnswerSessionController {
	private final AnswerSessionService answers;

	@PostMapping("/api/question-groups/{id}/answer-start")
	AnswerSessionResponse start(
		@PathVariable("id")
		long groupId,
		@AuthenticationPrincipal
		JwtPrincipal principal) {
		return AnswerSessionResponse.from(groupId, answers.start(groupId, principal.userId()));
	}

	@PostMapping("/api/question-groups/{id}/answer-end")
	AnswerSessionResponse end(
		@PathVariable("id")
		long groupId,
		@AuthenticationPrincipal
		JwtPrincipal principal) {
		return AnswerSessionResponse.from(groupId, answers.end(groupId, principal.userId()));
	}
}
