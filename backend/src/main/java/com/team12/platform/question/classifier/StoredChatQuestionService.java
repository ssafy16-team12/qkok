package com.team12.platform.question.classifier;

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
		var stored = jdbc.sql("""
			SELECT m.id, m.content, m.user_id, m.deleted_at IS NOT NULL OR m.user_id = r.host_id AS ignored
			FROM chat_messages m JOIN chat_rooms r ON r.id = m.chat_room_id
			WHERE m.chat_room_id = :roomId AND m.chat_seq = :seq
			""")
			.param("roomId", roomId).param("seq", chatSeq)
			.query((row, index) -> new StoredChat(row.getLong("id"), row.getString("content"),
				row.getLong("user_id"), row.getBoolean("ignored")))
			.optional();
		if (stored.isEmpty()) {
			// Persister가 이미 지나간 순번인데 행이 없으면 같은 clientMsgId 재전송이라 저장을 건너뛴 채팅입니다.
			return persistProgress.isPersisted(roomId, chatSeq);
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
