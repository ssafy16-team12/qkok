package com.team12.platform.room.service;

import java.util.List;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.team12.platform.giveaway.service.ActiveGiveawayService;
import com.team12.platform.giveaway.service.ActiveGiveawayService.ActiveGiveaway;
import com.team12.platform.room.repository.RoomRepository;
import com.team12.platform.room.repository.RoomRepository.RoomDetails;
import com.team12.platform.room.service.RoomParticipationException.Reason;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@Service
@Profile("api")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class RoomParticipationService {
	private final RoomRepository rooms;
	private final ActiveGiveawayService giveaways;

	@Transactional
	public RoomVisit join(long roomId, long userId) {
		// 같은 행사의 입장은 함께 진행하고, 행사 상태 변경과의 순서를 잠금으로 정합니다.
		var room = rooms.lockForParticipation(roomId)
			.orElseThrow(() -> new RoomParticipationException(Reason.ROOM_NOT_FOUND));
		if ("ENDED".equals(room.status())) {
			throw new RoomParticipationException(Reason.ROOM_ENDED);
		}
		rooms.insertParticipantIfAbsent(roomId, userId);
		return visit(room, userId);
	}

	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public RoomVisit findJoinedRoom(long roomId, long userId) {
		var room = rooms.findDetails(roomId)
			.orElseThrow(() -> new RoomParticipationException(Reason.ROOM_NOT_FOUND));
		if (!rooms.hasParticipant(roomId, userId)) {
			throw new RoomParticipationException(Reason.NOT_JOINED);
		}
		return visit(room, userId);
	}

	private RoomVisit visit(RoomDetails room, long userId) {
		Role role = room.hostId() == userId ? Role.HOST : Role.PARTICIPANT;
		return new RoomVisit(room.id(), room.title(), room.status(), role,
			"LIVE".equals(room.status()) ? giveaways.findByRoom(room.id()) : List.of());
	}

	public record RoomVisit(long id, String title, String status, Role myRole, List<ActiveGiveaway> activeGiveaways) {
	}

	public enum Role {
		HOST,
		PARTICIPANT
	}
}
