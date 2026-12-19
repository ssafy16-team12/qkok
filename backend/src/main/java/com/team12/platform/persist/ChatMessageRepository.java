package com.team12.platform.persist;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@Repository
@Profile("persister")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class ChatMessageRepository {
	private final JdbcClient jdbc;

	/**
	 * 묶음을 한 문장으로 넣는다. 같은 사용자의 같은 {@code clientMsgId} 재전송은 건너뛴다.
	 * {@code (chat_room_id, chat_seq)} 충돌은 순번 데이터 문제이므로 예외로 드러낸다(SPEC 16.2).
	 *
	 * @return 새로 저장된 채팅만, {@code seq} 오름차순
	 */
	public List<PersistedChat> insertNew(long roomId, List<StreamChat> chats) {
		if (chats.isEmpty()) {
			return List.of();
		}
		var values = new StringBuilder();
		for (int i = 0; i < chats.size(); i++) {
			if (i > 0) {
				values.append(", ");
			}
			values.append("(:roomId, :seq").append(i).append(", :user").append(i).append(", :text").append(i)
				.append(", :client").append(i).append(", :accepted").append(i).append(')');
		}
		var statement = jdbc.sql("""
			INSERT INTO chat_messages (chat_room_id, chat_seq, user_id, content, client_msg_id, received_at)
			VALUES %s
			ON CONFLICT (chat_room_id, user_id, client_msg_id) DO NOTHING
			RETURNING id, chat_seq, user_id, received_at
			""".formatted(values))
			.param("roomId", roomId);
		for (int i = 0; i < chats.size(); i++) {
			var chat = chats.get(i);
			statement = statement.param("seq" + i, chat.seq())
				.param("user" + i, chat.userId())
				.param("text" + i, chat.text())
				.param("client" + i, chat.clientMsgId())
				.param("accepted" + i, chat.acceptedAt().atOffset(ZoneOffset.UTC));
		}
		return statement
			.query((row, index) -> new PersistedChat(row.getLong("id"), row.getLong("chat_seq"),
				row.getLong("user_id"), row.getObject("received_at", OffsetDateTime.class).toInstant()))
			.list()
			.stream()
			.sorted((left, right) -> Long.compare(left.seq(), right.seq()))
			.toList();
	}
}
