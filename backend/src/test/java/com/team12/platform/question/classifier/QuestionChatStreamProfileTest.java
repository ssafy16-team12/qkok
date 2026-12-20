package com.team12.platform.question.classifier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.LinkedHashSet;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.StringRedisTemplate;

import com.team12.platform.question.classifier.QuestionChatStreamConsumer.RoomStream;

class QuestionChatStreamProfileTest {
	private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
	private final ApplicationContextRunner context = new ApplicationContextRunner()
		.withUserConfiguration(QuestionChatStreamScheduler.class, QuestionChatStreamConsumer.class)
		.withBean(StringRedisTemplate.class, () -> redis)
		.withBean(StoredChatQuestionService.class, () -> mock(StoredChatQuestionService.class));

	@ParameterizedTest
	@ValueSource(strings = {"api", "chat", "persister", "push"})
	void otherProfilesDoNotLoadConsumer(String profile) {
		context.withPropertyValues("spring.profiles.active=" + profile)
			.run(app -> {
				assertThat(app).doesNotHaveBean(QuestionChatStreamScheduler.class);
				assertThat(app).doesNotHaveBean(QuestionChatStreamConsumer.class);
			});
	}

	@Test
	void visitsOtherRoomsBeforeContinuingAndCapsEvenAConstantBacklog() {
		var consumer = mock(QuestionChatStreamConsumer.class);
		var busy = new RoomStream(1, "room:1");
		var quiet = new RoomStream(2, "room:2");
		when(consumer.discoverRooms()).thenReturn(new LinkedHashSet<>(List.of(busy, quiet)));
		when(consumer.readNew(busy)).thenReturn(true);
		var scheduler = new QuestionChatStreamScheduler(consumer);
		scheduler.refreshRooms();
		scheduler.readAndCheckPersistence();

		var order = inOrder(consumer);
		order.verify(consumer).readNew(busy);
		order.verify(consumer).readNew(quiet);
		order.verify(consumer, times(QuestionChatStreamScheduler.MAX_ROUNDS - 1)).readNew(busy);
		verify(consumer).readNew(quiet);
	}

	@Test
	void stopsPollingBeforeRedisShutsDown() {
		var consumer = mock(QuestionChatStreamConsumer.class);
		var scheduler = new QuestionChatStreamScheduler(consumer);
		scheduler.stopPolling();

		scheduler.refreshRooms();
		scheduler.readAndCheckPersistence();
		scheduler.recoverAbandoned();

		verifyNoInteractions(consumer);
	}

	@Test
	@SuppressWarnings("unchecked")
	void classifierProfileAutomaticallyDiscoversChatStreams() {
		Cursor<String> cursor = mock(Cursor.class);
		when(redis.scan(any())).thenReturn(cursor);

		context.withPropertyValues("spring.profiles.active=classifier")
			.run(app -> {
				assertThat(app).hasSingleBean(QuestionChatStreamScheduler.class);
				assertThat(app).hasSingleBean(QuestionChatStreamConsumer.class);
				verify(redis, timeout(3000).atLeastOnce()).scan(any());
			});
	}
}
