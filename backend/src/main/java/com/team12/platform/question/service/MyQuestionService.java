package com.team12.platform.question.service;

import java.util.List;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.team12.platform.common.exception.ApiException;
import com.team12.platform.question.repository.MyQuestionRepository;
import com.team12.platform.question.repository.MyQuestionRepository.Item;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@Service
@Profile("api")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class MyQuestionService {
	private final MyQuestionRepository repository;

	public List<Item> list(long eventId, long userId) {
		var event = repository.findForMember(eventId, userId)
			.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "행사를 찾을 수 없습니다."));
		if (!event.joined()) {
			throw new ApiException(HttpStatus.FORBIDDEN, "NOT_JOINED", "행사에 먼저 입장해 주세요.");
		}
		return event.questions();
	}

}
