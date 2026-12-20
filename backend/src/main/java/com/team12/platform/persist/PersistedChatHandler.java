package com.team12.platform.persist;

import java.util.List;

/**
 * 채팅 묶음 저장과 같은 트랜잭션에서 새로 저장된 채팅을 처리한다(예: 선착순 판정, PRIZE-07).
 * 예외를 던지면 채팅 저장과 커서 갱신이 함께 롤백되고 같은 묶음을 다시 처리한다.
 * persister 역할의 Bean으로 등록하면 {@link ChatBatchPersister}가 순서대로 호출한다.
 */
public interface PersistedChatHandler {
	/**
	 * @param chats {@code seq} 오름차순
	 */
	void onPersisted(long roomId, List<PersistedChat> chats);
}
