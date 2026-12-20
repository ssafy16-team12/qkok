package com.team12.platform.notify.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.team12.platform.common.exception.ApiException;
import com.team12.platform.common.security.JwtPrincipal;
import com.team12.platform.notify.repository.NotificationRepository;
import com.team12.platform.notify.repository.NotificationRepository.NotificationRow;

import tools.jackson.databind.json.JsonMapper;

class NotificationControllerTest {
	private static final JwtPrincipal USER = new JwtPrincipal(42L, "token", Instant.parse("2099-01-01T00:00:00Z"));
	private static final OffsetDateTime AT = OffsetDateTime.of(2026, 12, 21, 1, 2, 3, 0, ZoneOffset.UTC);

	private final NotificationRepository notifications = mock(NotificationRepository.class);
	private final NotificationController controller = new NotificationController(notifications);

	@Test
	@DisplayName("한 건 더 있으면 마지막 항목 ID를 nextBefore로 주고, payload는 JSON 객체 그대로 보낸다")
	void returnsPageWithNextBefore() {
		when(notifications.findMine(42L, null, 3)).thenReturn(List.of(
			row(9, "{\"eventId\": 3}"), row(8, "{\"eventId\": 3}"), row(5, "{\"eventId\": 3}")));

		var page = controller.list(USER, null, 2);

		assertThat(page.items()).extracting(NotificationController.NotificationItem::id).containsExactly(9L, 8L);
		assertThat(page.nextBefore()).isEqualTo(8L);
		String json = JsonMapper.builder().build().writeValueAsString(page);
		assertThat(json).contains("\"payload\":{\"eventId\": 3}").contains("\"createdAt\":\"2026-12-21T01:02:03Z\"");
	}

	@Test
	@DisplayName("마지막 쪽이면 nextBefore는 null이고, 기본 20건을 읽는다")
	void lastPageHasNoNextBefore() {
		when(notifications.findMine(42L, 8L, 21)).thenReturn(List.of(row(5, "{}")));

		var page = controller.list(USER, 8L, null);

		assertThat(page.items()).hasSize(1);
		assertThat(page.nextBefore()).isNull();
		verify(notifications).findMine(42L, 8L, 21);
	}

	@Test
	@DisplayName("limit가 1 미만이거나 50 초과, before가 1 미만이면 400")
	void rejectsInvalidPaging() {
		assertThatThrownBy(() -> controller.list(USER, null, 0)).isInstanceOf(ApiException.class);
		assertThatThrownBy(() -> controller.list(USER, null, 51)).isInstanceOf(ApiException.class);
		assertThatThrownBy(() -> controller.list(USER, 0L, 10)).isInstanceOf(ApiException.class);
	}

	private static NotificationRow row(long id, String payload) {
		return new NotificationRow(id, "WON", 3, payload, AT);
	}
}
