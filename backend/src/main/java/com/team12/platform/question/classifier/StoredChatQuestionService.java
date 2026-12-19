package com.team12.platform.question.classifier;

import java.util.Optional;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.team12.platform.persist.ChatPersistProgress;
import com.team12.platform.question.classifier.QuestionRuleClassifier.Decision;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@Service
@Profile("classifier")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class StoredChatQuestionService {
	private final JdbcClient jdbc;
	private final ChatPersistProgress persistProgress;
	private final QuestionRuleClassifier rules = new QuestionRuleClassifier();

	/**
	 * 채팅이 아직 커밋되지 않았으면 false를 반환해 소비자가 같은 메시지를 다시 처리할 수 있게 합니다.
	 * 재전송 중복이라 저장되지 않은 채팅은 처리 완료(true)로 봅니다.
	 */
	@Transactional
	public boolean register(long roomId, long chatSeq) {
		var stored = findStored(roomId, chatSeq);
		if (stored.isEmpty()) {
			if (!persistProgress.isPersisted(roomId, chatSeq)) {
				return false;
			}
			// 첫 조회와 진행 확인 사이에 Persister가 커밋했을 수 있습니다. 커서와 채팅 행은 같은 트랜잭션에서
			// 커밋되므로, 진행을 확인한 뒤 다시 읽어도 행이 없을 때만 재전송 중복으로 건너뛴 채팅입니다.
			stored = findStored(roomId, chatSeq);
			if (stored.isEmpty()) {
				return true;
			}
		}
		var message = stored.get();
		if (message.ignored()) {
			return true;
		}
		Decision decision = rules.classify(message.text());
		if (decision != Decision.DROP) {
			insertQuestion(roomId, message, decision == Decision.QUESTION ? "PENDING_EMBED" : "CANDIDATE");
		}
		return true;
	}

	private Optional<StoredChat> findStored(long roomId, long chatSeq) {
		return jdbc.sql("""
			SELECT m.id, m.content, m.user_id, m.deleted_at IS NOT NULL OR m.user_id = r.host_id AS ignored
			FROM chat_messages m JOIN chat_rooms r ON r.id = m.chat_room_id
			WHERE m.chat_room_id = :roomId AND m.chat_seq = :seq
			""")
			.param("roomId", roomId).param("seq", chatSeq)
			.query((row, index) -> new StoredChat(row.getLong("id"), row.getString("content"),
				row.getLong("user_id"), row.getBoolean("ignored")))
			.optional();
	}

	private void insertQuestion(long roomId, StoredChat message, String stage) {
		jdbc.sql("SELECT pg_advisory_xact_lock(:roomId)")
			.param("roomId", roomId).query((row, index) -> true).single();
		jdbc.sql("""
			INSERT INTO questions (chat_room_id, chat_message_id, user_id, status, stage, source)
			VALUES (:roomId, :messageId, :userId, 'AUTO', :stage, 'RULE')
			ON CONFLICT (chat_message_id) DO NOTHING
			""")
			.param("roomId", roomId).param("messageId", message.id()).param("userId", message.userId())
			.param("stage", stage).update();
	}

	private record StoredChat(long id, String text, long userId, boolean ignored) {
	}
}
