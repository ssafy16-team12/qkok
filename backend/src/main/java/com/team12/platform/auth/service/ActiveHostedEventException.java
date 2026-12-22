package com.team12.platform.auth.service;

/** 호스트로 있는 행사가 예정·진행 중이면 탈퇴하지 않는다. */
public class ActiveHostedEventException extends RuntimeException {
	public ActiveHostedEventException() {
		super("진행 중이거나 예정된 행사가 있어 탈퇴할 수 없습니다.");
	}
}
