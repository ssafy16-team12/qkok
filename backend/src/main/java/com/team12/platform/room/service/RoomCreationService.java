package com.team12.platform.room.service;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.team12.platform.room.repository.RoomRepository;

@Service
@Profile("api")
public class RoomCreationService {
	private static final int MAX_TITLE_LENGTH = 200;
	private static final int MAX_JOIN_CODE_ATTEMPTS = 5;

	private final RoomRepository repository;
	private final JoinCodeGenerator joinCodeGenerator;

	RoomCreationService(RoomRepository repository, JoinCodeGenerator joinCodeGenerator) {
		this.repository = repository;
		this.joinCodeGenerator = joinCodeGenerator;
	}

	@Transactional
	public CreatedRoom create(long hostId, String title) {
		String trimmedTitle = title == null ? "" : title.strip();
		if (trimmedTitle.isEmpty() || trimmedTitle.codePointCount(0, trimmedTitle.length()) > MAX_TITLE_LENGTH) {
			throw new InvalidRoomTitleException();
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
