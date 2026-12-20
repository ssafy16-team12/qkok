package com.team12.platform.common.realtime;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import tools.jackson.databind.json.JsonMapper;

class RoomEventPublisherTest {
	private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
	private final RoomEventPublisher publisher = new RoomEventPublisher(redis, JsonMapper.builder().build());

	@AfterEach
	void clearSynchronization() {
		if (TransactionSynchronizationManager.isSynchronizationActive()) {
			TransactionSynchronizationManager.clearSynchronization();
		}
	}

	@Test
	void sendsImmediatelyOutsideATransactionWithTheTypeFirst() {
		var fields = new LinkedHashMap<String, Object>();
		fields.put("giveawayId", 7);
		fields.put("status", "DRAWN");

		publisher.publishAfterCommit(42, "GIVEAWAY_DRAWN", fields);

		verify(redis).convertAndSend(RoomEventPublisher.CHANNEL,
			"{\"roomId\":42,\"event\":{\"type\":\"GIVEAWAY_DRAWN\",\"giveawayId\":7,\"status\":\"DRAWN\"}}");
	}

	@Test
	void waitsForCommitAndSkipsRollback() {
		TransactionSynchronizationManager.initSynchronization();
		publisher.publishAfterCommit(42, "GIVEAWAY_CLOSED", Map.of("giveawayId", 7));
		verify(redis, never()).convertAndSend(anyString(), anyString());

		var synchronizations = TransactionSynchronizationManager.getSynchronizations();
		synchronizations.forEach(sync -> sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
		verify(redis, never()).convertAndSend(anyString(), anyString());

		synchronizations.forEach(TransactionSynchronization::afterCommit);
		verify(redis).convertAndSend(eq(RoomEventPublisher.CHANNEL), anyString());
	}

	@Test
	void doesNotFailTheCallerWhenRedisIsDown() {
		doThrow(new RedisConnectionFailureException("down")).when(redis).convertAndSend(anyString(), anyString());

		publisher.publishAfterCommit(42, "GIVEAWAY_DRAWN", Map.of("giveawayId", 7));
	}
}
