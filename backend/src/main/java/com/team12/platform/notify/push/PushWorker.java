package com.team12.platform.notify.push;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Semaphore;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import com.team12.platform.notify.push.PushNotificationRepository.ClaimedNotification;
import com.team12.platform.notify.repository.PushSubscriptionRepository;
import com.team12.platform.notify.repository.PushSubscriptionRepository.PushSubscription;

import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.json.JsonMapper;

/**
 * 커밋된 알림을 선점해 사용자의 모든 구독에 Web Push로 보낸다(SPEC 16.9). 하나라도 수락되면 SENT,
 * 구독이 없거나 모두 404/410이면 SKIPPED, 그 밖의 실패만 남으면 나중에 다시 보낸다.
 *
 * <p>발송을 기다리는 동안(최대 10초) 같은 Worker의 다른 스케줄 작업이 밀리지 않도록 전용 스레드에서 돈다
 * ({@link PushWorkerConfiguration}).
 */
@Slf4j
@Component
@Profile("push")
@EnableConfigurationProperties(PushSettings.class)
class PushWorker {
	static final int MAX_IN_FLIGHT = 10;
	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final PushNotificationRepository notifications;
	private final PushSubscriptionRepository subscriptions;
	private final WebPushSender sender;
	private final boolean enabled;
	private final Semaphore slots = new Semaphore(MAX_IN_FLIGHT);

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

	/**
	 * 빈 발송 슬롯 수만큼만 선점하고 기다리지 않는다. 한 알림이 끝나면 그 슬롯은 다음 주기에 다시 채운다(SPEC 16.9
	 * freeSlots). 요청마다 10초 제한이 있어 알림 하나는 30초 선점 시간 안에 끝난다.
	 *
	 * @return 이번 주기에 시작한 발송이 모두 끝나면 완료되는 future(테스트용)
	 */
	CompletableFuture<Void> sendDue() {
		if (!enabled) {
			return CompletableFuture.completedFuture(null);
		}
		try {
			int free = slots.availablePermits();
			if (free == 0) {
				return CompletableFuture.completedFuture(null);
			}
			UUID token = UUID.randomUUID();
			List<CompletableFuture<Void>> started = new ArrayList<>();
			for (var notification : notifications.claim(token, free)) {
				started.add(start(notification, token));
			}
			return CompletableFuture.allOf(started.toArray(CompletableFuture[]::new));
		} catch (RuntimeException e) {
			log.warn("Web Push 발송 주기 실패", e);
			return CompletableFuture.completedFuture(null);
		}
	}

	private CompletableFuture<Void> start(ClaimedNotification notification, UUID token) {
		slots.acquireUninterruptibly();
		CompletableFuture<Void> delivery;
		try {
			delivery = deliver(notification, token);
		} catch (RuntimeException e) {
			delivery = CompletableFuture.failedFuture(e);
		}
		return delivery.handle((ignored, failure) -> {
			slots.release();
			if (failure != null) {
				// 선점은 30초 뒤 풀려 다시 시도된다
				log.warn("Web Push 발송 실패 notificationId={}", notification.id(), failure);
			}
			return null;
		});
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
				subscriptions.deleteIfUnchanged(targets.get(i), notification.userId());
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
