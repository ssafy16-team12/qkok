package com.team12.platform.question.answer;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.team12.platform.common.exception.ApiException;
import com.team12.platform.question.repository.AnswerRepository;
import com.team12.platform.question.repository.AnswerRepository.Answer;
import com.team12.platform.question.repository.AnswerRepository.Group;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@Service
@Profile("api")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class AnswerService {
	private final AnswerRepository repository;

	@Transactional
	public Answer start(long groupId, long userId) {
		var group = lockForHost(groupId, userId);
		if (!"LIVE".equals(group.roomStatus())) {
			throw invalidState();
		}
		return switch (group.groupStatus()) {
			case "ANSWERING" -> currentAnswer(group);
			case "OPEN" -> {
				var answer = repository.start(group.roomId(), groupId);
				repository.notifyAskers(groupId);
				yield answer;
			}
			default -> throw invalidState();
		};
	}

	@Transactional
	public Answer end(long groupId, long userId) {
		var answer = currentAnswer(lockForHost(groupId, userId));
		return switch (answer.status()) {
			case "ANSWERING" -> repository.end(groupId);
			case "ANSWERED" -> answer;
			default -> throw invalidState();
		};
	}

	private Answer currentAnswer(Group group) {
		boolean completed = "ANSWERED".equals(group.groupStatus());
		if (group.startedAt() == null || completed != (group.endedAt() != null)) {
			throw invalidState();
		}
		return new Answer(group.groupStatus(), group.startedAt(), group.endedAt());
	}

	private Group lockForHost(long groupId, long userId) {
		var group = repository.lockGroup(groupId)
			.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "질문 묶음을 찾을 수 없습니다."));
		if (group.hostId() != userId) {
			throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "행사 호스트만 답변을 관리할 수 있습니다.");
		}
		return group;
	}

	private ApiException invalidState() {
		return new ApiException(HttpStatus.CONFLICT, "INVALID_STATE", "현재 상태에서는 답변을 변경할 수 없습니다.");
	}
}
