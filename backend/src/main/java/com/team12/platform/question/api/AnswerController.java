package com.team12.platform.question.api;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import com.team12.platform.common.security.JwtPrincipal;
import com.team12.platform.question.answer.AnswerService;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@RestController
@Profile("api")
@ConditionalOnProperty(prefix = "qkok.auth.google", name = "enabled", havingValue = "true")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class AnswerController {
	private final AnswerService answers;

	@PostMapping("/api/question-groups/{id}/answer-start")
	AnswerResponse start(
		@PathVariable("id")
		long groupId,
		@AuthenticationPrincipal
		JwtPrincipal principal) {
		return AnswerResponse.from(groupId, answers.start(groupId, principal.userId()));
	}

	@PostMapping("/api/question-groups/{id}/answer-end")
	AnswerResponse end(
		@PathVariable("id")
		long groupId,
		@AuthenticationPrincipal
		JwtPrincipal principal) {
		return AnswerResponse.from(groupId, answers.end(groupId, principal.userId()));
	}
}
