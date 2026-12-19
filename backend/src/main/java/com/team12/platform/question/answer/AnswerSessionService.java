package com.team12.platform.question.answer;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.team12.platform.common.exception.ApiException;
import com.team12.platform.question.repository.AnswerSessionRepository;
import com.team12.platform.question.repository.AnswerSessionRepository.Group;
import com.team12.platform.question.repository.AnswerSessionRepository.Session;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@Service
@Profile("api")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class AnswerSessionService {
	private final AnswerSessionRepository sessions;

	@Transactional
	public Session start(long groupId, long userId) {
		var group = lockForHost(groupId, userId);
		if (!"LIVE".equals(group.roomStatus())) {
			throw invalidState();
		}
		return switch (group.groupStatus()) {
			case "ANSWERING" -> sessions.latest(groupId).filter(session -> session.endedAt() == null)
				.orElseThrow(this::invalidState);
			case "OPEN", "ANSWERED" -> {
				var session = sessions.start(groupId);
				sessions.notifyAskers(groupId, session.id());
				yield session;
			}
			default -> throw invalidState();
		};
	}

	@Transactional
	public Session end(long groupId, long userId) {
		var group = lockForHost(groupId, userId);
		return switch (group.groupStatus()) {
			case "ANSWERING" -> sessions.end(groupId).orElseThrow(this::invalidState);
			case "ANSWERED" -> sessions.latest(groupId).filter(session -> session.endedAt() != null)
				.orElseThrow(this::invalidState);
			default -> throw invalidState();
		};
	}

	private Group lockForHost(long groupId, long userId) {
		var group = sessions.lockGroup(groupId)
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
