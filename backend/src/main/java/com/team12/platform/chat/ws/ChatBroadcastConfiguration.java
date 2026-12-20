package com.team12.platform.chat.ws;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("chat")
class ChatBroadcastConfiguration {
	private static final long INTERVAL_MILLIS = 100;

	@Bean(destroyMethod = "shutdownNow")
	ScheduledExecutorService chatBroadcastExecutor(ChatBroadcaster broadcaster) {
		ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(task -> {
			Thread thread = new Thread(task, "chat-broadcast");
			thread.setDaemon(true);
			return thread;
		});
		executor.scheduleWithFixedDelay(broadcaster::broadcastOnce, INTERVAL_MILLIS, INTERVAL_MILLIS,
			TimeUnit.MILLISECONDS);
		return executor;
	}
}
