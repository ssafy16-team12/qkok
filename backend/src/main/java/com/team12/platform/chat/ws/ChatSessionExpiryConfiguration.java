package com.team12.platform.chat.ws;

import java.time.Instant;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("chat")
class ChatSessionExpiryConfiguration {
	private static final long SWEEP_SECONDS = 5;

	@Bean
	ChatSessionRegistry chatSessionRegistry() {
		return new ChatSessionRegistry();
	}

	@Bean(destroyMethod = "shutdownNow")
	ScheduledExecutorService chatSessionExpiryExecutor(ChatSessionRegistry registry) {
		ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(task -> {
			Thread thread = new Thread(task, "chat-session-expiry");
			thread.setDaemon(true);
			return thread;
		});
		executor.scheduleWithFixedDelay(
			() -> registry.closeExpired(Instant.now()), SWEEP_SECONDS, SWEEP_SECONDS, TimeUnit.SECONDS);
		return executor;
	}
}
