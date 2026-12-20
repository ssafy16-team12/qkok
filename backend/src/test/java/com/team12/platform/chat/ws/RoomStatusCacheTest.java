package com.team12.platform.chat.ws;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;

import com.team12.platform.room.service.RoomQueryService;
import com.team12.platform.room.service.RoomStatus;

class RoomStatusCacheTest {
	private final RoomQueryService rooms = mock(RoomQueryService.class);
	private final RoomStatusCache cache = new RoomStatusCache(rooms);

	@Test
	@DisplayName("LIVE는 기억해서 다시 조회하지 않는다")
	void remembersLive() {
		when(rooms.findStatus(7L)).thenReturn(Optional.of(RoomStatus.LIVE));

		assertThat(cache.status(7L)).contains(RoomStatus.LIVE);
		assertThat(cache.status(7L)).contains(RoomStatus.LIVE);
		verify(rooms, times(1)).findStatus(7L);
	}

	@Test
	@DisplayName("SCHEDULED는 기억하지 않아 시작되면 바로 LIVE를 본다")
	void requeriesScheduled() {
		when(rooms.findStatus(7L)).thenReturn(Optional.of(RoomStatus.SCHEDULED), Optional.of(RoomStatus.LIVE));

		assertThat(cache.status(7L)).contains(RoomStatus.SCHEDULED);
		assertThat(cache.status(7L)).contains(RoomStatus.LIVE);
		verify(rooms, times(2)).findStatus(7L);
	}

	@Test
	@DisplayName("조회 실패는 기억하지 않고 다음 호출에서 다시 조회한다")
	void doesNotRememberFailure() {
		when(rooms.findStatus(7L)).thenThrow(new QueryTimeoutException("timeout"))
			.thenReturn(Optional.of(RoomStatus.LIVE));

		assertThatThrownBy(() -> cache.status(7L)).isInstanceOf(QueryTimeoutException.class);
		assertThat(cache.status(7L)).contains(RoomStatus.LIVE);
	}

	@Test
	@DisplayName("LIVE는 1분 뒤 다시 조회해 종료를 알아챈다")
	void rechecksLiveAfterOneMinute() {
		var clock = new AtomicLong();
		var cache = new RoomStatusCache(rooms, clock::get);
		when(rooms.findStatus(7L)).thenReturn(Optional.of(RoomStatus.LIVE), Optional.of(RoomStatus.ENDED));

		assertThat(cache.status(7L)).contains(RoomStatus.LIVE);
		clock.addAndGet(RoomStatusCache.LIVE_RECHECK.toNanos() - 1);
		assertThat(cache.status(7L)).contains(RoomStatus.LIVE);
		clock.addAndGet(1);
		assertThat(cache.status(7L)).contains(RoomStatus.ENDED);
		clock.addAndGet(RoomStatusCache.LIVE_RECHECK.toNanos());
		assertThat(cache.status(7L)).contains(RoomStatus.ENDED);
		verify(rooms, times(2)).findStatus(7L);
	}
}
