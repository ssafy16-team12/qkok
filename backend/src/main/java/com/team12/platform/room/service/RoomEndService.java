package com.team12.platform.room.service;

import java.time.OffsetDateTime;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.team12.platform.chat.lua.ChatClosureService;
import com.team12.platform.common.exception.ApiException;
import com.team12.platform.giveaway.service.GiveawayClosureService;
import com.team12.platform.room.repository.RoomRepository;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@Service
@Profile("api")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class RoomEndService {
	private final RoomRepository rooms;
	private final ChatClosureService chat;
	private final GiveawayClosureService giveaways;

	@Transactional
	public EndedRoom end(long roomId, long userId) {
		var room = rooms.lockForEnd(roomId)
			.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "행사를 찾을 수 없습니다."));
		if (room.hostId() != userId) {
			throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "행사 호스트만 종료할 수 있습니다.");
		}
		if ("ENDED".equals(room.status())) {
			return new EndedRoom(roomId, room.status(), room.endedAt());
		}
		if (!"LIVE".equals(room.status())) {
			throw new ApiException(HttpStatus.CONFLICT, "INVALID_STATE", "진행 중인 행사만 종료할 수 있습니다.");
		}

		// Redis 차단은 DB 롤백 후에도 유지한다. 재요청 시 같은 경계로 종료를 마친다.
		String boundary = chat.close(roomId);
		var endedAt = rooms.markEnded(roomId, boundary);
		giveaways.cancelActive(roomId, endedAt);
		return new EndedRoom(roomId, "ENDED", endedAt);
	}

	public record EndedRoom(long id, String status, OffsetDateTime endedAt) {
	}
}
