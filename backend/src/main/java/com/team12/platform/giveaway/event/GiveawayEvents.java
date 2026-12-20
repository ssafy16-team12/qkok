package com.team12.platform.giveaway.event;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import com.team12.platform.common.realtime.RoomEventPublisher;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * 경품 카드 상태 동기화(PRIZE-05). 경품 상태가 실제로 바뀐 트랜잭션이 커밋되면 방 전체에 알린다(SPEC 8.3).
 * 모든 이벤트에 바뀐 뒤의 {@code status}를 담아, 노드 사이에서 순서가 바뀌어 도착해도 화면이 상태로 판단할 수 있게 한다.
 */
@Component
@Profile({"api", "persister", "redis-recovery"})
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class GiveawayEvents {
	public static final String ANNOUNCED = "GIVEAWAY_ANNOUNCED";
	public static final String OPENED = "GIVEAWAY_OPENED";
	public static final String CLOSED = "GIVEAWAY_CLOSED";
	public static final String DRAWN = "GIVEAWAY_DRAWN";
	public static final String REOPENED = "GIVEAWAY_REOPENED";

	private final RoomEventPublisher publisher;

	/** 경품 생성. 선착순은 {@code SCHEDULED}, 랜덤은 {@code OPEN}이다. 시작 전이라 {@code opensAt}은 null이다. */
	public void announced(long roomId, long giveawayId, String type, String prizeName, int capacity, String status) {
		publisher.publishAfterCommit(roomId, ANNOUNCED, fields("giveawayId", giveawayId, "giveawayType", type,
			"prizeName", prizeName, "capacity", capacity, "opensAt", null, "status", status));
	}

	/** 선착순 시작. 실제 시작 시각은 Redis 시각이다. */
	public void opened(long roomId, long giveawayId, OffsetDateTime opensAt) {
		publisher.publishAfterCommit(roomId, OPENED, fields("giveawayId", giveawayId, "opensAt", opensAt.toString(),
			"status", "OPEN"));
	}

	/** 선착순 마감(상한 도달·재고 소진·장애 뒤 종료) 또는 랜덤 응모 마감. 랜덤은 추첨 전이라 당첨 수가 0이다. */
	public void closed(long roomId, long giveawayId, int winnerCount) {
		publisher.publishAfterCommit(roomId, CLOSED, fields("giveawayId", giveawayId, "winnerCount", winnerCount,
			"status", "CLOSED"));
	}

	/** 랜덤 추첨 완료. 화면은 현황판을 다시 읽는다. */
	public void drawn(long roomId, long giveawayId, int winnerCount) {
		publisher.publishAfterCommit(roomId, DRAWN, fields("giveawayId", giveawayId, "winnerCount", winnerCount,
			"status", "DRAWN"));
	}

	/** 장애 뒤 랜덤 마감 무효(OPS-02). 다시 응모를 받는다. */
	public void reopened(long roomId, long giveawayId) {
		publisher.publishAfterCommit(roomId, REOPENED, fields("giveawayId", giveawayId, "status", "OPEN"));
	}

	private static Map<String, Object> fields(Object... namesAndValues) {
		var result = new LinkedHashMap<String, Object>();
		for (int i = 0; i < namesAndValues.length; i += 2) {
			result.put((String)namesAndValues[i], namesAndValues[i + 1]);
		}
		return result;
	}
}
