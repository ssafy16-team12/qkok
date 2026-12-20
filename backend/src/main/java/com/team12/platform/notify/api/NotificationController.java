package com.team12.platform.notify.api;

import java.util.List;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.annotation.JsonRawValue;
import com.team12.platform.common.exception.ApiException;
import com.team12.platform.common.security.JwtPrincipal;
import com.team12.platform.notify.repository.NotificationRepository;
import com.team12.platform.notify.repository.NotificationRepository.NotificationRow;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * 내 알림 내역(NOTI-03, SPEC 8.2). 기기 Push를 받지 못해도 앱에서 답변 시작, 당첨, 기프티콘 지급 기록을 확인한다.
 */
@RestController
@Profile("api")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class NotificationController {
	static final int DEFAULT_LIMIT = 20;
	static final int MAX_LIMIT = 50;

	private final NotificationRepository notifications;

	@GetMapping("/api/me/notifications")
	NotificationPage list(
		@AuthenticationPrincipal
		JwtPrincipal principal,
		@RequestParam(name = "before", required = false)
		Long before,
		@RequestParam(name = "limit", required = false)
		Integer limit) {
		int size = limit == null ? DEFAULT_LIMIT : limit;
		if (size < 1 || size > MAX_LIMIT || before != null && before < 1) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED",
				"limit는 1 이상 " + MAX_LIMIT + " 이하, before는 1 이상이어야 합니다.");
		}
		// 다음 쪽이 있는지 알려고 한 건 더 읽는다
		List<NotificationRow> rows = notifications.findMine(principal.userId(), before, size + 1);
		boolean hasMore = rows.size() > size;
		List<NotificationItem> items = rows.stream().limit(size).map(NotificationItem::from).toList();
		Long nextBefore = hasMore ? items.getLast().id() : null;
		return new NotificationPage(items, nextBefore);
	}

	record NotificationPage(List<NotificationItem> items, Long nextBefore) {
	}

	/**
	 * @param eventId 알림이 생긴 행사. payload가 비어 있는 오래된 알림도 행사 화면으로 이동할 수 있다
	 * @param payload 기록한 그대로의 JSON 객체(SPEC 8.3 알림 종류별 내용). 기록된 내용이 없으면 빈 객체
	 */
	record NotificationItem(long id, String type, long eventId, @JsonRawValue String payload, String createdAt) {
		static NotificationItem from(NotificationRow row) {
			return new NotificationItem(row.id(), row.type(), row.eventId(), row.payload(),
				row.createdAt().toInstant().toString());
		}
	}
}
