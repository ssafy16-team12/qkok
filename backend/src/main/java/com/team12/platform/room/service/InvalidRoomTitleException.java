package com.team12.platform.room.service;

public class InvalidRoomTitleException extends RuntimeException {
	public InvalidRoomTitleException() {
		super("행사 제목은 앞뒤 공백을 제외하고 1자 이상 200자 이하여야 합니다.");
	}
}
