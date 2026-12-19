package com.team12.platform.question.classifier;

import java.util.ArrayList;
import java.util.List;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.team12.platform.persist.ChatPersistProgress;
import com.team12.platform.question.classifier.QuestionRuleClassifier.Decision;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@Service
@Profile({"classifier", "question-recovery"})
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class StoredChatQuestionService {
	private static final int PAGE_SIZE = 200;
	private final JdbcClient jdbc;
	private final ObjectProvider<ChatPersistProgress> progress;
	private final QuestionRuleClassifier rules = new QuestionRuleClassifier();

	/**
	 * 채팅이 아직 커밋되지 않았으면 false를 반환해 소비자가 같은 메시지를 다시 처리할 수 있게 합니다.
	 */
	@Transactional
	public boolean register(long roomId, long chatSeq) {
		if (readAndRegister(roomId, chatSeq, chatSeq).scanned() != 0) {
			return true;
		}
		if (!progress.getObject().isPersisted(roomId, chatSeq)) {
			return false;
		}
		// 첫 조회와 커서 확인 사이에 채팅 저장이 커밋됐다면 ACK 전에 후보를 등록한다.
		readAndRegister(roomId, chatSeq, chatSeq);
		return true;
	}

	/** 양 끝을 포함하며, 호출마다 최대 한 페이지를 커밋합니다. */
	@Transactional
	public RecoveryPage recoverPage(long roomId, long fromSeq, long toSeq) {
		if (roomId < 1 || fromSeq < 1 || fromSeq > toSeq) {
			throw new IllegalArgumentException("행사 ID와 채팅 순번 구간을 확인해 주세요.");
		}
		return readAndRegister(roomId, fromSeq, toSeq);
	}

	private RecoveryPage readAndRegister(long roomId, long fromSeq, long toSeq) {
		var messages = jdbc.sql("""
			SELECT m.id, m.chat_seq, m.content, m.user_id, m.deleted_at IS NOT NULL OR m.user_id = r.host_id AS ignored
			FROM chat_messages m JOIN chat_rooms r ON r.id = m.chat_room_id
			WHERE m.chat_room_id = :roomId AND m.chat_seq BETWEEN :fromSeq AND :toSeq
			ORDER BY m.chat_seq LIMIT :limit
			""")
			.param("roomId", roomId).param("fromSeq", fromSeq).param("toSeq", toSeq).param("limit", PAGE_SIZE)
			.query((row, index) -> new StoredChat(row.getLong("id"), row.getLong("chat_seq"),
				row.getString("content"), row.getLong("user_id"), row.getBoolean("ignored")))
			.list();

		List<Candidate> candidates = new ArrayList<>();
		for (var message : messages) {
			if (message.ignored()) {
				continue;
			}
			Decision decision = rules.classify(message.text());
			if (decision != Decision.DROP) {
				String stage = decision == Decision.QUESTION ? "PENDING_EMBED" : "CANDIDATE";
				candidates.add(new Candidate(message.id(), message.userId(), stage));
			}
		}
		long lastSeq = messages.isEmpty() ? 0 : messages.getLast().seq();
		return new RecoveryPage(messages.size(), insertQuestions(roomId, candidates), lastSeq);
	}

	private int insertQuestions(long roomId, List<Candidate> candidates) {
		if (candidates.isEmpty()) {
			return 0;
		}
		jdbc.sql("SELECT pg_advisory_xact_lock(:roomId)")
			.param("roomId", roomId).query((row, index) -> true).single();
		if (candidates.size() == 1) {
			var item = candidates.getFirst();
			return jdbc.sql("""
				INSERT INTO questions (chat_room_id, chat_message_id, user_id, status, stage, source)
				VALUES (:roomId, :messageId, :userId, 'AUTO', :stage, 'RULE')
				ON CONFLICT (chat_message_id) DO NOTHING
				""")
				.param("roomId", roomId).param("messageId", item.messageId()).param("userId", item.userId())
				.param("stage", item.stage()).update();
		}
		// 복구 중 행사 잠금을 잡은 채 후보마다 DB를 왕복하지 않는다.
		return jdbc.sql("""
			INSERT INTO questions (chat_room_id, chat_message_id, user_id, status, stage, source)
			SELECT :roomId, message_id, user_id, 'AUTO', stage, 'RULE'
			FROM unnest(:ids, :users, :stages) WITH ORDINALITY AS c(message_id, user_id, stage, pos)
			ORDER BY pos
			ON CONFLICT (chat_message_id) DO NOTHING
			""")
			.param("roomId", roomId)
			.param("ids", new SqlArrayValue("bigint", candidates.stream().map(Candidate::messageId).toArray()))
			.param("users", new SqlArrayValue("bigint", candidates.stream().map(Candidate::userId).toArray()))
			.param("stages", new SqlArrayValue("text", candidates.stream().map(Candidate::stage).toArray()))
			.update();
	}

	public record RecoveryPage(int scanned, int inserted, long lastSeq) {
		public boolean hasMore(long toSeq) {
			return scanned == PAGE_SIZE && lastSeq < toSeq;
		}
	}

	private record StoredChat(long id, long seq, String text, long userId, boolean ignored) {
	}

	private record Candidate(long messageId, long userId, String stage) {
	}
}
