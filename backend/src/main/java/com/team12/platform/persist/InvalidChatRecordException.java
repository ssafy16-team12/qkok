package com.team12.platform.persist;

/**
 * Stream 레코드를 채팅으로 저장할 수 없다. 다시 시도해도 같은 결과이므로 해당 방 처리를 멈춘다.
 * 메시지에는 필드 이름만 담고 본문 값은 담지 않는다.
 */
public class InvalidChatRecordException extends RuntimeException {
	InvalidChatRecordException(String field) {
		super("채팅 Stream 레코드의 " + field + " 필드를 저장할 수 없습니다.");
	}
}
