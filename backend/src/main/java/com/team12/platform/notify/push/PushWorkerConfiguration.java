package com.team12.platform.notify.push;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("push")
class PushWorkerConfiguration {
	@Bean(destroyMethod = "shutdownNow")
	ScheduledExecutorService pushWorkerExecutor(PushWorker worker, PushSettings settings) {
		ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(task -> {
			Thread thread = new Thread(task, "push-worker");
			thread.setDaemon(true);
			return thread;
		});
		long interval = settings.pollInterval().toMillis();
		executor.scheduleWithFixedDelay(worker::sendDue, interval, interval, TimeUnit.MILLISECONDS);
		return executor;
	}
}
