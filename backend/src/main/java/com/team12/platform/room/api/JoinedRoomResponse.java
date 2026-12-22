package com.team12.platform.room.api;

import java.time.OffsetDateTime;

import com.team12.platform.room.service.RoomParticipationService.JoinedRoom;
import com.team12.platform.room.service.RoomParticipationService.Role;

record JoinedRoomResponse(long id, String title, String status, Role myRole, OffsetDateTime joinedAt) {
	static JoinedRoomResponse from(JoinedRoom room) {
		return new JoinedRoomResponse(room.id(), room.title(), room.status(), room.myRole(), room.joinedAt());
	}
}
