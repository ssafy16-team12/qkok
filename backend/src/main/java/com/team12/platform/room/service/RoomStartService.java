package com.team12.platform.room.service;

import java.time.OffsetDateTime;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.team12.platform.room.repository.RoomRepository;
import com.team12.platform.room.service.RoomStartException.Reason;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@Service
@Profile("api")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class RoomStartService {
	private final RoomRepository rooms;

	@Transactional
	public StartedRoom start(long roomId, long userId) {
		var room = rooms.lockForStart(roomId)
			.orElseThrow(() -> new RoomStartException(Reason.ROOM_NOT_FOUND));
		if (room.hostId() != userId) {
			throw new RoomStartException(Reason.NOT_HOST);
		}
		return switch (room.status()) {
			case "SCHEDULED" -> new StartedRoom(room.id(), "LIVE", rooms.markStarted(room.id()));
			case "LIVE" -> new StartedRoom(room.id(), room.status(), room.startedAt());
			case "ENDED" -> throw new RoomStartException(Reason.ROOM_ENDED);
			default -> throw new IllegalStateException("지원하지 않는 행사 상태입니다.");
		};
	}

	public record StartedRoom(long id, String status, OffsetDateTime startedAt) {
	}
}
