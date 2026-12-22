package com.team12.platform.auth.service;

public class InvalidNicknameException extends RuntimeException {
	public InvalidNicknameException() {
		super("닉네임은 2자 이상 20자 이하여야 합니다.");
	}
}
