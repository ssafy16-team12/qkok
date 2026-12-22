package com.team12.platform.room.service;

import java.time.OffsetDateTime;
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
	// 참여 이력 화면은 최근 행사만 보여 준다. 더 오래된 이력의 페이지 나누기는 추후 구현이다.
	static final int MAX_JOINED_ROOMS = 50;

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

	@Transactional(readOnly = true)
	public List<JoinedRoom> findJoinedRooms(long userId) {
		return rooms.findJoinedRooms(userId, MAX_JOINED_ROOMS).stream()
			.map(room -> new JoinedRoom(room.id(), room.title(), room.status(), role(room.hostId(), userId),
				room.joinedAt()))
			.toList();
	}

	private static Role role(long hostId, long userId) {
		return hostId == userId ? Role.HOST : Role.PARTICIPANT;
	}

	private RoomVisit visit(RoomDetails room, long userId) {
		return new RoomVisit(room.id(), room.title(), room.status(), role(room.hostId(), userId),
			"LIVE".equals(room.status()) ? giveaways.findByRoom(room.id()) : List.of());
	}

	public record RoomVisit(long id, String title, String status, Role myRole, List<ActiveGiveaway> activeGiveaways) {
	}

	public record JoinedRoom(long id, String title, String status, Role myRole, OffsetDateTime joinedAt) {
	}

	public enum Role {
		HOST,
		PARTICIPANT
	}
}
