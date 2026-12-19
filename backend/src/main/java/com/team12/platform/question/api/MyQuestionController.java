package com.team12.platform.question.api;

import java.util.List;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.team12.platform.common.security.JwtPrincipal;
import com.team12.platform.question.service.MyQuestionService;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@RestController
@Profile("api")
@ConditionalOnProperty(prefix = "qkok.auth.google", name = "enabled", havingValue = "true")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class MyQuestionController {
	private final MyQuestionService questions;

	@GetMapping("/api/me/questions")
	List<MyQuestionResponse> list(
		@AuthenticationPrincipal
		JwtPrincipal principal,
		@RequestParam("eventId")
		long eventId) {
		return questions.list(eventId, principal.userId()).stream().map(MyQuestionResponse::from).toList();
	}
}
