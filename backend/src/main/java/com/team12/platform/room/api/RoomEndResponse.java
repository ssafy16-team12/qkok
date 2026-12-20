package com.team12.platform.room.api;

import java.time.OffsetDateTime;

import com.team12.platform.room.service.RoomEndService.EndedRoom;

record RoomEndResponse(long id, String status, OffsetDateTime endedAt) {
	static RoomEndResponse from(EndedRoom room) {
		return new RoomEndResponse(room.id(), room.status(), room.endedAt());
	}
}
