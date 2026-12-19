package com.team12.platform.persist;

import java.time.Instant;

/**
 * 이번 묶음에서 새로 저장된 채팅. 재전송으로 건너뛴 채팅은 포함하지 않는다.
 *
 * @param messageId {@code chat_messages.id}
 * @param acceptedAt 채팅 접수 시각({@code received_at})
 */
public record PersistedChat(long messageId, long seq, long userId, Instant acceptedAt) {
}
