package com.team12.platform.persist;

import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.team12.platform.chat.lua.ChatKeys;
import com.team12.platform.persist.ChatStreamCleanupRepository.RoomState;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import lombok.extern.slf4j.Slf4j;

/**
 * 채팅 Stream 안전 정리(CHAT-10, SPEC 7.2·16.11). 주기마다 방 Stream과 종료 표시를 찾아 정리한다.
 *
 * <ul>
 * <li>진행 중 행사: Persister 커서, 분류기 Consumer Group의 마지막 전달 위치·처리 대기 목록의 가장 앞 ID, 전파 보관 여유 시간 중
 * 가장 앞선 위치보다 오래된 채팅만 {@code XTRIM MINID}로 지운다.</li>
 * <li>종료된 행사: 저장·분류가 종료 경계({@code chat_rooms.end_stream_id})까지 끝나고 전파 여유 시간이 지나면 Stream을 지우고,
 * 순번과 종료 표시에 만료를 건다. 오래 막히면 경보 로그를 남긴다.</li>
 * </ul>
 *
 * <p>Chat 서버(CHAT-130)는 방별 읽기 위치를 노드 메모리에만 두므로 노드 위치 대신 접수 시각(Stream ID) 기준 여유 시간
 * ({@code qkok.stream-cleanup.chat-retention})으로 전파 중인 채팅을 보호한다. 판정과 정리는 방마다 Lua 하나로 원자적으로
 * 실행한다. 분류기 그룹이 없으면 처음부터 읽을 수 있으므로 지우지 않는다.
 *
 * <p>종료 행사인데 종료 경계·종료 표시가 없거나, Stream이 유실돼 저장이 종료 경계에 못 미친 경우는 삭제·만료를 보류하고 경보를
 * 남긴다({@value #ALERTS}). 종료 표시 보관 시간은 {@link #MIN_ENDED_KEY_TTL}보다 짧게 설정할 수 없다.
 */
@Slf4j
@Component
@EnableScheduling
@Profile("persister")
@ConditionalOnProperty(name = "qkok.stream-cleanup.enabled", havingValue = "true", matchIfMissing = true)
class ChatStreamCleanupWorker {
	static final String CLASSIFIER_GROUP = "classifier";
	/**
	 * 종료 표시·순번 보관 하한. Chat 노드는 방의 LIVE 상태를 최대 1분 기억하고(RoomStatusCache), 재전송은 60초 안에 오므로
	 * 그보다 넉넉히 남긴다. 이보다 짧으면 종료 뒤 접수를 막는 표시가 노드 캐시보다 먼저 사라진다.
	 */
	static final Duration MIN_ENDED_KEY_TTL = Duration.ofMinutes(10);
	static final String ALERTS = "qkok.stream-cleanup.alerts";
	private static final Pattern ROOM_KEY = Pattern.compile("room:\\{([1-9][0-9]{0,18})}:(chat|ended)");
	private static final int SCAN_COUNT = 500;

	@SuppressWarnings("rawtypes")
	private static final RedisScript<List> TRIM = RedisScript.of(new ClassPathResource("lua/trim_chat_stream.lua"),
		List.class);
	@SuppressWarnings("rawtypes")
	private static final RedisScript<List> FINISH = RedisScript.of(
		new ClassPathResource("lua/finish_ended_chat.lua"), List.class);

	private final StringRedisTemplate redis;
	private final ChatStreamCleanupRepository rooms;
	private final Duration chatRetention;
	private final Duration endedKeyTtl;
	private final Duration alertAfter;
	private final Map<Long, Long> waitingSince = new ConcurrentHashMap<>();
	private final Map<Long, Long> alertedAt = new ConcurrentHashMap<>();
	private final Counter alerts;

	ChatStreamCleanupWorker(StringRedisTemplate redis, ChatStreamCleanupRepository rooms,
		@Value("${qkok.stream-cleanup.chat-retention:60s}")
		Duration chatRetention,
		@Value("${qkok.stream-cleanup.ended-key-ttl:7d}")
		Duration endedKeyTtl,
		@Value("${qkok.stream-cleanup.alert-after:10m}")
		Duration alertAfter, ObjectProvider<MeterRegistry> meterRegistry) {
		if (!chatRetention.isPositive() || !alertAfter.isPositive()) {
			throw new IllegalArgumentException("Stream 정리의 보관 여유 시간과 경보 기준 시간은 0보다 커야 합니다.");
		}
		if (endedKeyTtl.compareTo(MIN_ENDED_KEY_TTL) < 0) {
			throw new IllegalArgumentException("qkok.stream-cleanup.ended-key-ttl은 " + MIN_ENDED_KEY_TTL.toMinutes()
				+ "분 이상이어야 합니다. 종료 표시가 Chat 노드의 LIVE 캐시보다 먼저 사라지면 안 됩니다.");
		}
		this.redis = redis;
		this.rooms = rooms;
		this.chatRetention = chatRetention;
		this.endedKeyTtl = endedKeyTtl;
		this.alertAfter = alertAfter;
		this.alerts = Counter.builder(ALERTS)
			.description("종료된 행사의 채팅 Stream을 정리하지 못해 낸 경보 수")
			.register(meterRegistry.getIfAvailable(SimpleMeterRegistry::new));
	}

	@Scheduled(fixedDelayString = "${qkok.stream-cleanup.interval:10s}")
	void cleanUp() {
		List<RoomState> states;
		try {
			states = rooms.findStates(discoverRooms());
		} catch (DataAccessException ex) {
			log.warn("채팅 Stream 정리 대상 조회를 다음 주기에 다시 시도합니다. error={}", ex.getClass().getSimpleName());
			return;
		}
		for (var room : states) {
			try {
				cleanUp(room);
			} catch (DataAccessException ex) {
				log.warn("채팅 Stream 정리를 다음 주기에 다시 시도합니다. roomId={} error={}", room.id(),
					ex.getClass().getSimpleName());
			}
		}
	}

	/**
	 * @return Lua 결과 상태(테스트·로그용)
	 */
	String cleanUp(RoomState room) {
		if ("ENDED".equals(room.status()) && room.endStreamId() != null) {
			List<?> result = redis.execute(FINISH,
				List.of(ChatKeys.chat(room.id()), ChatKeys.seq(room.id()), ChatKeys.ended(room.id())),
				room.endStreamId(), room.cursor(), Long.toString(chatRetention.toMillis()), CLASSIFIER_GROUP,
				Long.toString(endedKeyTtl.toSeconds()));
			String status = String.valueOf(result.getFirst());
			trackWaiting(room.id(), status);
			return status;
		}
		if (!"LIVE".equals(room.status()) && !"ENDED".equals(room.status())) {
			return "SKIPPED";
		}
		List<?> result = redis.execute(TRIM, List.of(ChatKeys.chat(room.id())), room.cursor(),
			Long.toString(chatRetention.toMillis()), CLASSIFIER_GROUP);
		String status = String.valueOf(result.getFirst());
		if ("ENDED".equals(room.status())) {
			// 종료 경계를 기록하지 못한 종료 행사: 저장·분류가 끝난 앞부분만 줄이고 삭제는 보류한다.
			String waiting = "NONE".equals(status) ? "NONE" : "WAIT_END_BOUNDARY";
			trackWaiting(room.id(), waiting);
			return waiting;
		}
		return status;
	}

	/** 채팅 Stream이 있거나 종료 표시가 남은 방. 중복 확인 키처럼 수가 많은 키는 훑지 않는다. */
	private Set<Long> discoverRooms() {
		var ids = new HashSet<Long>();
		for (String pattern : List.of("room:{*}:chat", "room:{*}:ended")) {
			try (var keys = redis.scan(ScanOptions.scanOptions().match(pattern).count(SCAN_COUNT).build())) {
				keys.forEachRemaining(key -> {
					var match = ROOM_KEY.matcher(key);
					if (match.matches()) {
						ids.add(Long.parseLong(match.group(1)));
					}
				});
			}
		}
		return ids;
	}

	/**
	 * 종료된 행사의 정리가 기준 시간 넘게 막히면 그 시간마다 한 번 경보를 낸다. Stream이 유실돼 저장이 종료 경계에 못 미친
	 * 경우({@code _LOST})는 바로 경보를 낸다.
	 */
	private void trackWaiting(long roomId, String status) {
		if (!status.startsWith("WAIT_")) {
			waitingSince.remove(roomId);
			alertedAt.remove(roomId);
			return;
		}
		long now = System.nanoTime();
		long since = waitingSince.computeIfAbsent(roomId, id -> now);
		Long lastAlert = alertedAt.get(roomId);
		boolean waitedLong = status.endsWith("_LOST") || now - since >= alertAfter.toNanos();
		if (waitedLong && (lastAlert == null || now - lastAlert >= alertAfter.toNanos())) {
			alertedAt.put(roomId, now);
			alerts.increment();
			log.error("[경보] 종료된 행사의 채팅 Stream을 정리하지 못하고 있습니다. roomId={} reason={} waited={}s", roomId,
				status, Duration.ofNanos(now - since).toSeconds());
		}
	}
}
