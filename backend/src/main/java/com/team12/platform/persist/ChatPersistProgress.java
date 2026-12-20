package com.team12.platform.persist;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * 채팅 저장 완료 여부를 다른 Worker(질문 분류기, 질문 후보 복구 실행, Redis 장애 복구 도구)에 알려 준다. 팀 분담상 C가 제공하고 B가 사용하는 "저장 완료" 경계다.
 *
 * <p>Persister는 같은 사용자의 같은 {@code clientMsgId} 재전송을 저장하지 않고 건너뛴다. 그 순번에는
 * {@code chat_messages} 행이 생기지 않으므로, 행 조회만으로는 "아직 저장 전"과 "중복이라 건너뜀"을 구분할 수 없다.
 * 이 클래스는 커서가 지나간 순번인지로 둘을 구분한다.
 */
@Component
@Profile({"persister", "classifier", "question-recovery", "redis-recovery"})
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class ChatPersistProgress {
	private final JdbcClient jdbc;

	/**
	 * @return Persister가 이 순번까지 처리를 마쳤으면 true. 이 순번의 행이 없다면 재전송 중복으로 건너뛴 채팅이다.
	 */
	public boolean isPersisted(long roomId, long chatSeq) {
		return chatSeq > 0 && chatSeq <= lastPersistedSequence(roomId);
	}

	public long lastPersistedSequence(long roomId) {
		return jdbc.sql("SELECT last_chat_seq FROM room_cursor WHERE chat_room_id = :roomId")
			.param("roomId", roomId)
			.query(Long.class)
			.optional().orElse(0L);
	}

	/**
	 * 랜덤 추첨 저장 경계(PRIZE-11). Persister 커서가 {@code streamId} 위치까지 저장을 마쳤으면 true다.
	 * {@code 0-0}(마감 때 채팅이 없었음)은 항상 true다.
	 */
	public boolean hasPersistedThrough(long roomId, String streamId) {
		if (RoomCursorRepository.START.equals(streamId)) {
			return true;
		}
		return jdbc.sql("SELECT last_stream_id FROM room_cursor WHERE chat_room_id = :roomId")
			.param("roomId", roomId)
			.query(String.class)
			.optional()
			.map(last -> StreamIds.compare(last, streamId) >= 0)
			.orElse(false);
	}
}
