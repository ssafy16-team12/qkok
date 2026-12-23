package com.team12.platform.chat.ws;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.messaging.simp.SimpMessageSendingOperations;

class ChatBroadcasterTest {
	private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
	private final SimpMessageSendingOperations messaging = mock(SimpMessageSendingOperations.class);
	private final ChatBroadcaster broadcaster = new ChatBroadcaster(redis, mock(RecentChatHistory.class), messaging);

	@Test
	@DisplayName("경계 순번을 읽지 못하면 그 세션에만 ROOM_JOIN_FAILED를 보낸다")
	void notifiesJoinFailureToSession() {
		when(redis.opsForStream()).thenThrow(new RedisConnectionFailureException("down"));

		broadcaster.join(7L, "session-1", 42L);

		verify(messaging).convertAndSend("/queue/events-user" + "session-1",
			new ChatBroadcaster.RoomJoinFailed("ROOM_JOIN_FAILED", 7L));
	}
}
