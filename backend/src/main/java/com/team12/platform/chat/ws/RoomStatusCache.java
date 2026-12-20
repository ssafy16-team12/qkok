package com.team12.platform.chat.ws;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import com.team12.platform.room.service.RoomQueryService;
import com.team12.platform.room.service.RoomStatus;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * 방 상태는 SCHEDULED → LIVE → ENDED로만 바뀌므로 LIVE, ENDED는 한 번 보면 노드 메모리에 기억한다.
 * SCHEDULED는 곧 바뀔 수 있어 기억하지 않고 매번 DB를 본다. 조회 실패는 그대로 던진다.
 */
@Component
@Profile("chat")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class RoomStatusCache {
	private final RoomQueryService rooms;
	private final Map<Long, RoomStatus> known = new ConcurrentHashMap<>();

	Optional<RoomStatus> status(long roomId) {
		RoomStatus remembered = known.get(roomId);
		if (remembered != null) {
			return Optional.of(remembered);
		}
		Optional<RoomStatus> found = rooms.findStatus(roomId);
		if (found.isEmpty() || found.get() == RoomStatus.SCHEDULED) {
			return found;
		}
		// 늦게 끝난 LIVE 조회가 먼저 기억된 ENDED를 덮지 않도록 더 뒤 단계를 남긴다
		return Optional.of(known.merge(roomId, found.get(), RoomStatusCache::later));
	}

	private static RoomStatus later(RoomStatus current, RoomStatus incoming) {
		return current.compareTo(incoming) >= 0 ? current : incoming;
	}
}
