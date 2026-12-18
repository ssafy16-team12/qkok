package com.team12.platform.room.service;

public final class RoomStartException extends RuntimeException {
	private final Reason reason;

	public RoomStartException(Reason reason) {
		super(reason.name());
		this.reason = reason;
	}

	public Reason reason() {
		return reason;
	}

	public enum Reason {
		ROOM_NOT_FOUND,
		NOT_HOST,
		ROOM_ENDED
	}
}
