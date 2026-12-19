package com.team12.platform.persist;

import java.util.ArrayList;
import java.util.List;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Persister 한 묶음(SPEC 16.2). Stream에서 DB 커서 다음 채팅을 읽고, 한 트랜잭션에서
 * ① 커서 조건부 UPDATE(펜싱) ② {@code chat_messages} INSERT ③ 새로 저장된 채팅 처리({@link PersistedChatHandler})를 한다.
 * 하나라도 실패하면 셋 모두 롤백되어 다음 시도에서 같은 묶음을 다시 처리한다.
 */
@Service
@Profile("persister")
@EnableConfigurationProperties(PersisterSettings.class)
public class ChatBatchPersister {
	private final RoomCursorRepository cursors;
	private final ChatMessageRepository messages;
	private final ChatStreamReader stream;
	private final List<PersistedChatHandler> handlers;
	private final JdbcClient jdbc;
	private final TransactionTemplate transactions;
	private final int batchSize;

	ChatBatchPersister(RoomCursorRepository cursors, ChatMessageRepository messages, ChatStreamReader stream,
		List<PersistedChatHandler> handlers, JdbcClient jdbc, PlatformTransactionManager transactionManager,
		PersisterSettings settings) {
		this.cursors = cursors;
		this.messages = messages;
		this.stream = stream;
		this.handlers = List.copyOf(handlers);
		this.jdbc = jdbc;
		this.transactions = new TransactionTemplate(transactionManager);
		this.transactions.setTimeout((int)settings.transactionTimeout().toSeconds());
		this.batchSize = settings.batchSize();
	}

	/**
	 * 방의 다음 묶음을 저장한다.
	 *
	 * @throws InvalidChatRecordException Stream 레코드를 저장할 수 없을 때
	 * @throws org.springframework.dao.DataIntegrityViolationException 순번 충돌 등 데이터 제약 위반
	 */
	public BatchResult persistNext(long roomId) {
		String cursor = cursors.findLast(roomId).orElse(RoomCursorRepository.START);
		var records = stream.readAfter(roomId, cursor, batchSize);
		if (records.isEmpty()) {
			return BatchResult.IDLE;
		}
		var chats = new ArrayList<StreamChat>(records.size());
		for (var record : records) {
			chats.add(StreamChat.parse(record.id(), record.fields()));
		}
		String next = records.getLast().id();
		long lastChatSeq = chats.stream().mapToLong(StreamChat::seq).max().orElseThrow();
		return transactions.execute(status -> {
			// 경품 행 등 다른 잠금을 오래 기다리지 않는다(SPEC 16.2). 넘으면 묶음 전체를 롤백한다.
			jdbc.sql("SET LOCAL lock_timeout = '2s'").update();
			if (cursors.advance(roomId, cursor, next, lastChatSeq) == 0) {
				return BatchResult.FENCED;
			}
			var persisted = messages.insertNew(roomId, chats);
			if (!persisted.isEmpty()) {
				handlers.forEach(handler -> handler.onPersisted(roomId, persisted));
			}
			return BatchResult.PERSISTED;
		});
	}

	public enum BatchResult {
		/** 묶음을 커밋했다(재전송만 있어 새 행이 없어도 커서는 전진). */
		PERSISTED,
		/** 커서 다음에 읽을 채팅이 없다. */
		IDLE,
		/** 다른 Worker가 먼저 커서를 옮겼다. 이 Worker는 방 처리를 멈춘다. */
		FENCED
	}
}
