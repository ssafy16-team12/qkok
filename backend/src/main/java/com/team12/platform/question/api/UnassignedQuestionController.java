package com.team12.platform.question.api;

import java.util.List;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import com.team12.platform.common.security.JwtPrincipal;
import com.team12.platform.question.service.UnassignedQuestionService;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@RestController
@Profile("api")
@ConditionalOnProperty(prefix = "qkok.auth.google", name = "enabled", havingValue = "true")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class UnassignedQuestionController {
	private final UnassignedQuestionService questions;

	@GetMapping("/api/events/{id}/questions/unverified")
	List<UnassignedQuestionResponse> unverified(
		@AuthenticationPrincipal
		JwtPrincipal principal,
		@PathVariable("id")
		long eventId) {
		return questions.unverified(eventId, principal.userId()).stream().map(UnassignedQuestionResponse::from)
			.toList();
	}

	@GetMapping("/api/events/{id}/questions/ungrouped")
	List<UnassignedQuestionResponse> ungrouped(
		@AuthenticationPrincipal
		JwtPrincipal principal,
		@PathVariable("id")
		long eventId) {
		return questions.ungrouped(eventId, principal.userId()).stream().map(UnassignedQuestionResponse::from).toList();
	}
}
