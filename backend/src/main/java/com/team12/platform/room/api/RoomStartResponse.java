package com.team12.platform.room.api;

import java.time.OffsetDateTime;

import com.team12.platform.room.service.RoomStartService.StartedRoom;

record RoomStartResponse(long id, String status, OffsetDateTime startedAt) {
	static RoomStartResponse from(StartedRoom room) {
		return new RoomStartResponse(room.id(), room.status(), room.startedAt());
	}
}
