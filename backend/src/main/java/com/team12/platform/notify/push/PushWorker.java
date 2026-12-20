package com.team12.platform.notify.push;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.team12.platform.notify.push.PushNotificationRepository.ClaimedNotification;
import com.team12.platform.notify.repository.PushSubscriptionRepository;
import com.team12.platform.notify.repository.PushSubscriptionRepository.PushSubscription;

import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.json.JsonMapper;

/**
 * 커밋된 알림을 선점해 사용자의 모든 구독에 Web Push로 보낸다(SPEC 16.9). 하나라도 수락되면 SENT,
 * 구독이 없거나 모두 404/410이면 SKIPPED, 그 밖의 실패만 남으면 나중에 다시 보낸다.
 */
@Slf4j
@Component
@EnableScheduling
@Profile("push")
@EnableConfigurationProperties(PushSettings.class)
class PushWorker {
	static final int BATCH_LIMIT = 10;
	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final PushNotificationRepository notifications;
	private final PushSubscriptionRepository subscriptions;
	private final WebPushSender sender;
	private final boolean enabled;

	PushWorker(PushNotificationRepository notifications, PushSubscriptionRepository subscriptions,
		WebPushSender sender, PushSettings settings) {
		this.notifications = notifications;
		this.subscriptions = subscriptions;
		this.sender = sender;
		this.enabled = settings.configured();
		if (!enabled) {
			log.warn("VAPID 키(VAPID_PUBLIC_KEY, VAPID_PRIVATE_KEY)가 없어 Web Push를 발송하지 않습니다.");
		}
	}

	@Scheduled(fixedDelayString = "${qkok.push.poll-interval:500ms}")
	void sendDue() {
		if (!enabled) {
			return;
		}
		try {
			UUID token = UUID.randomUUID();
			List<CompletableFuture<Void>> inFlight = new ArrayList<>();
			for (var notification : notifications.claim(token, BATCH_LIMIT)) {
				inFlight.add(deliver(notification, token));
			}
			// 요청마다 10초 제한이 있어 묶음 전체가 30초 선점 시간 안에 끝난다
			CompletableFuture.allOf(inFlight.toArray(CompletableFuture[]::new)).join();
		} catch (RuntimeException e) {
			log.warn("Web Push 발송 주기 실패", e);
		}
	}

	private CompletableFuture<Void> deliver(ClaimedNotification notification, UUID token) {
		List<PushSubscription> targets = subscriptions.findByUser(notification.userId());
		if (targets.isEmpty()) {
			notifications.complete(notification.id(), token, "SKIPPED");
			return CompletableFuture.completedFuture(null);
		}
		byte[] message = PushMessages.toPushBody(JSON, notification.id(), notification.type(),
			notification.payload());
		List<CompletableFuture<Integer>> results = targets.stream().map(target -> sender.send(target, message))
			.toList();
		return CompletableFuture.allOf(results.toArray(CompletableFuture[]::new))
			.thenRun(() -> finish(notification, token, targets, results.stream().map(CompletableFuture::join)
				.toList()));
	}

	private void finish(ClaimedNotification notification, UUID token, List<PushSubscription> targets,
		List<Integer> statuses) {
		boolean accepted = false;
		boolean retryable = false;
		for (int i = 0; i < targets.size(); i++) {
			int status = statuses.get(i);
			if (status >= 200 && status < 300) {
				accepted = true;
				subscriptions.markSuccess(targets.get(i).id());
			} else if (status == 404 || status == WebPushSender.GONE) {
				subscriptions.delete(targets.get(i).id());
			} else {
				retryable = true;
				log.warn("Web Push 실패 notificationId={} status={}", notification.id(), status);
			}
		}
		if (accepted) {
			notifications.complete(notification.id(), token, "SENT");
		} else if (retryable) {
			notifications.retryLater(notification.id(), token);
		} else {
			notifications.complete(notification.id(), token, "SKIPPED");
		}
	}
}
