package com.team12.platform.persist;

/**
 * 판정 처리기({@link PersistedChatHandler})가 묶음을 롤백하고 같은 위치부터 다시 처리해 달라고 요청할 때 던진다.
 * 예: 판정 도중 쿠폰이 만료되어 배정할 쿠폰이 없어졌을 때. 이 예외 외의 처리기 예외는 그 방 처리를 멈춘다(SPEC 16.2).
 */
public class RetryableBatchException extends RuntimeException {
	public RetryableBatchException(String message) {
		super(message);
	}
}
