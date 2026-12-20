package com.team12.platform.chat.relay;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.redis.connection.DefaultMessage;
import org.springframework.messaging.simp.SimpMessageSendingOperations;

import tools.jackson.databind.json.JsonMapper;

class RoomEventRelayTest {
	private final SimpMessageSendingOperations messaging = mock(SimpMessageSendingOperations.class);
	private final RoomEventRelay.Listener listener = new RoomEventRelay.Listener(messaging,
		JsonMapper.builder().build());

	@Test
	void forwardsTheEventToTheRoomTopic() {
		listener.onMessage(message("""
			{"roomId":42,"event":{"type":"GIVEAWAY_CLOSED","giveawayId":7,"winnerCount":2,"status":"CLOSED"}}
			"""), null);

		verify(messaging).convertAndSend("/topic/events/42",
			(Object)Map.of("type", "GIVEAWAY_CLOSED", "giveawayId", 7, "winnerCount", 2, "status", "CLOSED"));
	}

	@ParameterizedTest
	@ValueSource(strings = {"not json", "{}", "{\"roomId\":0,\"event\":{\"type\":\"X\"}}",
		"{\"roomId\":\"abc\",\"event\":{\"type\":\"X\"}}", "{\"roomId\":1,\"event\":\"X\"}",
		"{\"roomId\":1,\"event\":{\"giveawayId\":1}}"})
	void dropsMalformedMessages(String body) {
		listener.onMessage(message(body), null);

		verify(messaging, never()).convertAndSend(anyString(), any(Object.class));
	}

	private static DefaultMessage message(String body) {
		return new DefaultMessage("qkok:room-events".getBytes(StandardCharsets.UTF_8),
			body.getBytes(StandardCharsets.UTF_8));
	}
}
