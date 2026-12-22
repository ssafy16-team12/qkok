package com.team12.platform.room.service;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.team12.platform.common.exception.ApiException;
import com.team12.platform.room.repository.RoomRepository;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@Service
@Profile("api")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class RoomCreationService {
	private static final int MAX_TITLE_LENGTH = 200;
	private static final int MAX_JOIN_CODE_ATTEMPTS = 5;

	private final RoomRepository repository;
	private final JoinCodeGenerator joinCodeGenerator;

	@Transactional
	public CreatedRoom create(long hostId, String title) {
		String trimmedTitle = title == null ? "" : title.strip();
		if (trimmedTitle.isEmpty() || trimmedTitle.codePointCount(0, trimmedTitle.length()) > MAX_TITLE_LENGTH) {
			throw new InvalidRoomTitleException();
		}
		if (!repository.lockActiveHost(hostId)) {
			// 탈퇴한 계정의 JWT가 아직 만료되지 않았을 수 있다.
			throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "로그인이 필요합니다.");
		}

		for (int attempt = 0; attempt < MAX_JOIN_CODE_ATTEMPTS; attempt++) {
			String joinCode = joinCodeGenerator.generate();
			var roomId = repository.insertRoom(hostId, trimmedTitle, joinCode);
			if (roomId.isPresent()) {
				repository.insertHostParticipation(roomId.get(), hostId);
				return new CreatedRoom(roomId.get(), joinCode);
			}
		}
		throw new IllegalStateException("고유한 행사 참여 코드를 생성할 수 없습니다.");
	}

	public record CreatedRoom(long id, String joinCode) {
	}
}
