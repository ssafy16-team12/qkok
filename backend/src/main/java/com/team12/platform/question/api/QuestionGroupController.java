package com.team12.platform.question.api;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.team12.platform.common.exception.ApiException;
import com.team12.platform.common.security.JwtPrincipal;
import com.team12.platform.question.service.QuestionGroupService;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@RestController
@Profile("api")
@ConditionalOnProperty(prefix = "qkok.auth.google", name = "enabled", havingValue = "true")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class QuestionGroupController {
	private static final List<String> DEFAULT_STATUSES = List.of("OPEN", "ANSWERING");
	private static final Set<String> VALID_STATUSES = Set.of("OPEN", "ANSWERING", "ANSWERED", "EXCLUDED");

	private final QuestionGroupService groups;

	@GetMapping("/api/events/{id}/question-groups")
	List<QuestionGroupResponse> list(
		@AuthenticationPrincipal
		JwtPrincipal principal,
		@PathVariable("id")
		long eventId,
		@RequestParam(name = "status", required = false)
		@Nullable
		String status) {
		return groups.listForHost(eventId, principal.userId(), requestedStatuses(status)).stream()
			.map(group -> new QuestionGroupResponse(group.groupId(), group.representativeText(), group.askerCount(),
				group.status(), group.questionCount()))
			.toList();
	}

	private static List<String> requestedStatuses(
		@Nullable
		String status) {
		if (status == null) {
			return DEFAULT_STATUSES;
		}
		var statuses = Arrays.stream(status.split(",", -1)).map(String::strip).distinct().toList();
		if (!VALID_STATUSES.containsAll(statuses)) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "status 필드에 올바른 질문 묶음 상태를 입력해 주세요.");
		}
		return statuses;
	}
}
