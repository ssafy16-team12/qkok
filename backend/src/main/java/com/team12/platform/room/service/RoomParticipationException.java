package com.team12.platform.room.service;

public final class RoomParticipationException extends RuntimeException {
	private final Reason reason;

	public RoomParticipationException(Reason reason) {
		super(reason.name());
		this.reason = reason;
	}

	public Reason reason() {
		return reason;
	}

	public enum Reason {
		ROOM_NOT_FOUND,
		NOT_JOINED,
		ROOM_ENDED
	}
}
