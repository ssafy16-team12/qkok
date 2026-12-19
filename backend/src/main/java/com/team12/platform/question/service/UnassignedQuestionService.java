package com.team12.platform.question.service;

import java.util.List;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.team12.platform.common.exception.ApiException;
import com.team12.platform.question.repository.UnassignedQuestionRepository;
import com.team12.platform.question.repository.UnassignedQuestionRepository.Item;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@Service
@Profile("api")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class UnassignedQuestionService {
	private final UnassignedQuestionRepository repository;

	public List<Item> unverified(long eventId, long userId) {
		return listForHost(eventId, userId, List.of("UNVERIFIED", "CANDIDATE"));
	}

	public List<Item> ungrouped(long eventId, long userId) {
		return listForHost(eventId, userId, List.of("PENDING_EMBED", "FAILED"));
	}

	private List<Item> listForHost(long eventId, long userId, List<String> stages) {
		var event = repository.findForHost(eventId, userId, stages)
			.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "행사를 찾을 수 없습니다."));
		if (!event.host()) {
			throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "행사 호스트만 질문 목록을 볼 수 있습니다.");
		}
		return event.questions();
	}

}
