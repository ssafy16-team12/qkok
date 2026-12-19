package com.team12.platform.chat.ws;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

import com.team12.platform.common.security.JwtChatConnections;
import com.team12.platform.common.security.JwtRevocations;

@Configuration(proxyBeanMethods = false)
@Profile("chat")
class ChatSessionExpiryConfiguration {
	private static final long SWEEP_SECONDS = 5;

	@Bean
	ChatSessionRegistry chatSessionRegistry(JwtChatConnections connections, JwtRevocations revocations) {
		return new ChatSessionRegistry(connections, revocations);
	}

	@Bean
	@ConditionalOnProperty(name = "qkok.chat.logout-listener-enabled", matchIfMissing = true)
	RedisMessageListenerContainer chatLogoutListener(RedisConnectionFactory factory, ChatSessionRegistry registry) {
		var container = new RedisMessageListenerContainer();
		container.setConnectionFactory(factory);
		container.addMessageListener((message, pattern) -> registry.closeRevoked(
			new String(message.getBody(), StandardCharsets.UTF_8)),
			new ChannelTopic(JwtChatConnections.LOGOUT_CHANNEL));
		return container;
	}

	@Bean(destroyMethod = "shutdownNow")
	ScheduledExecutorService chatSessionExpiryExecutor(ChatSessionRegistry registry) {
		ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(task -> {
			Thread thread = new Thread(task, "chat-session-expiry");
			thread.setDaemon(true);
			return thread;
		});
		executor.scheduleWithFixedDelay(
			() -> registry.reconcile(Instant.now()), SWEEP_SECONDS, SWEEP_SECONDS, TimeUnit.SECONDS);
		return executor;
	}
}
