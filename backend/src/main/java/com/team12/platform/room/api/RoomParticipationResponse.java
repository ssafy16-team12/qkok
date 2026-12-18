package com.team12.platform.room.api;

import com.team12.platform.room.service.RoomParticipationService.Role;
import com.team12.platform.room.service.RoomParticipationService.RoomVisit;

record RoomParticipationResponse(long id, String title, String status, Role myRole) {
	static RoomParticipationResponse from(RoomVisit visit) {
		return new RoomParticipationResponse(visit.id(), visit.title(), visit.status(), visit.myRole());
	}
}
