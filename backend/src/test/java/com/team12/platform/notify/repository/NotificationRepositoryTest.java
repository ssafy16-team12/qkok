package com.team12.platform.notify.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import com.team12.platform.notify.repository.NotificationRepository.NotificationRow;

@ActiveProfiles("api")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = "FLYWAY_ENABLED=true")
@Transactional
class NotificationRepositoryTest {
	@Autowired
	private JdbcTemplate database;

	@Autowired
	private NotificationRepository notifications;

	@Test
	@DisplayName("본인 알림만 최신순으로 읽고 before 아래로 이어 읽는다")
	void readsOwnNotificationsNewestFirst() {
		long me = user();
		long other = user();
		long room = room(me);
		long first = notification(me, room, "ANSWER_STARTED", 1);
		long second = notification(me, room, "WON", 2);
		long third = notification(me, room, "COUPON_ASSIGNED", 3);
		notification(other, room, "WON", 4);

		var page = notifications.findMine(me, null, 2);
		var rest = notifications.findMine(me, page.getLast().id(), 2);

		assertThat(page).extracting(NotificationRow::id).containsExactly(third, second);
		assertThat(rest).extracting(NotificationRow::id).containsExactly(first);
		assertThat(page.getFirst().type()).isEqualTo("COUPON_ASSIGNED");
		assertThat(page.getFirst().payload()).contains("\"eventId\"");
		assertThat(page.getFirst().createdAt()).isNotNull();
	}

	private long user() {
		return database.queryForObject("""
			INSERT INTO users (provider, provider_subject, nickname) VALUES ('google', ?, '사용자') RETURNING id
			""", Long.class, "noti-" + UUID.randomUUID());
	}

	private long room(long host) {
		return database.queryForObject("""
			INSERT INTO chat_rooms (host_id, title, join_code) VALUES (?, '행사', ?) RETURNING id
			""", Long.class, host, UUID.randomUUID().toString().substring(0, 8));
	}

	private long notification(long userId, long roomId, String type, long refId) {
		return database.queryForObject("""
			INSERT INTO notifications (user_id, event_id, type, ref_id, payload, due_at, push_status)
			VALUES (?, ?, ?, ?, jsonb_build_object('eventId', ?::bigint), now(), 'SENT')
			RETURNING id
			""", Long.class, userId, roomId, type, refId, roomId);
	}
}
