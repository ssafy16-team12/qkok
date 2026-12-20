package com.team12.platform.ops;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.Limit;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;

import com.team12.platform.chat.lua.ChatKeys;
import com.team12.platform.ops.ChatRecoveryRepository.Cursor;
import com.team12.platform.ops.ChatRecoveryRepository.StoredTail;
import com.team12.platform.persist.PersisterLease;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * Redis 기계 장애 런북(SPEC 10.1, 16.12)의 채팅 단계. AOF로 다시 띄운 Redis의 순번·Stream 위치를 DB 기준으로 맞춘다.
 *
 * <p>각 단계는 바꾸기 전과 후의 값을 돌려주며, 다시 실행해도 같은 결과가 된다. 순번과 Stream 위치는 올리기만 하고 내리지 않는다.
 */
@Service
@Profile("redis-recovery")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class ChatRecoveryService {
	/** 복구 도구가 Persister 임대에 쓰는 값의 접두사. 이 값이 있으면 Persister가 그 방을 맡지 못한다. */
	static final String RECOVERY_LEASE_PREFIX = "recovery:";
	/** 질문 분류기 Consumer Group(QuestionChatStreamConsumer). Stream을 새로 만들 때 함께 만든다. */
	static final String CLASSIFIER_GROUP = "classifier";

	@SuppressWarnings("rawtypes")
	private static final RedisScript<List> RAISE_SEQ = RedisScript.of("""
		local raw = redis.call('GET', KEYS[1])
		local current = raw and tonumber(raw) or 0
		if current < tonumber(ARGV[1]) then
			redis.call('SET', KEYS[1], ARGV[1])
			return {raw or '0', ARGV[1]}
		end
		return {raw or '0', raw or '0'}
		""", List.class);

	@SuppressWarnings("rawtypes")
	private static final RedisScript<List> RAISE_STREAM_ID = RedisScript.of("""
		local function parse(id)
			local ms, seq = string.match(id, '^(%d+)-(%d+)$')
			return tonumber(ms), tonumber(seq)
		end
		local function before(left, right)
			local lm, ls = parse(left)
			local rm, rs = parse(right)
			return lm < rm or (lm == rm and ls < rs)
		end
		if redis.call('EXISTS', KEYS[1]) == 0 then
			if ARGV[1] == '0-0' then
				return {'NONE', '', ''}
			end
			redis.call('XGROUP', 'CREATE', KEYS[1], ARGV[2], ARGV[1], 'MKSTREAM')
			redis.call('XSETID', KEYS[1], ARGV[1])
			return {'CREATED', '', ARGV[1]}
		end
		local info = redis.call('XINFO', 'STREAM', KEYS[1])
		local last
		for i = 1, #info, 2 do
			if info[i] == 'last-generated-id' then
				last = info[i + 1]
			end
		end
		if before(last, ARGV[1]) then
			redis.call('XSETID', KEYS[1], ARGV[1])
			return {'MOVED', last, ARGV[1]}
		end
		return {'KEPT', last, last}
		""", List.class);

	private static final RedisScript<Long> RELEASE_RECOVERY_LEASE = RedisScript.of("""
		local holder = redis.call('GET', KEYS[1])
		if holder and string.sub(holder, 1, string.len(ARGV[1])) == ARGV[1] then
			return redis.call('DEL', KEYS[1])
		end
		return 0
		""", Long.class);

	private final StringRedisTemplate redis;
	private final ChatRecoveryRepository database;

	/** 현재 Redis·DB 값. 유실 구간 기록(10단계)에 쓴다. */
	public RoomSnapshot inspect(long roomId) {
		requireRoom(roomId);
		var tail = streamTail(roomId);
		var stored = database.findStoredTail(roomId);
		var cursor = database.findCursor(roomId);
		return new RoomSnapshot(roomId, redis.opsForValue().get(ChatKeys.seq(roomId)),
			tail == null ? null : tail.id(), tail == null ? null : tail.seq(), tail == null ? null : tail.acceptedAt(),
			stored.map(StoredTail::chatSeq).orElse(null),
			stored.map(row -> row.receivedAt().toString()).orElse(null),
			cursor.map(Cursor::lastStreamId).orElse(null), cursor.map(Cursor::lastChatSeq).orElse(null),
			redis.opsForValue().get(PersisterLease.key(roomId)), Boolean.TRUE.equals(redis.hasKey(ChatKeys.paused(
				roomId))),
			Boolean.TRUE.equals(redis.hasKey(ChatKeys.ended(roomId))));
	}

	/** 2단계. 그 방의 새 채팅 접수를 멈춘다. */
	public Change pauseRoom(long roomId) {
		requireRoom(roomId);
		boolean before = Boolean.TRUE.equals(redis.hasKey(ChatKeys.paused(roomId)));
		redis.opsForValue().set(ChatKeys.paused(roomId), "1");
		return new Change("pause-room", before ? "paused" : "accepting", "paused");
	}

	/**
	 * 3단계. 복구 도구가 Persister 임대를 덮어써 그 방의 저장을 멈춘다. 맡고 있던 Persister는 다음 연장에서 임대를 잃고 멈추며,
	 * 진행 중인 묶음은 커밋 또는 롤백으로 끝난다. 그 시간을 {@code grace}만큼 기다린다. 다른 Persister도 그 방을 맡지 못한다.
	 */
	public Change stopPersister(long roomId, Duration grace) {
		requireRoom(roomId);
		String before = redis.opsForValue().get(PersisterLease.key(roomId));
		if (before != null && before.startsWith(RECOVERY_LEASE_PREFIX)) {
			return new Change("stop-persister", before, before);
		}
		String holder = RECOVERY_LEASE_PREFIX + UUID.randomUUID();
		redis.opsForValue().set(PersisterLease.key(roomId), holder);
		sleep(grace);
		return new Change("stop-persister", String.valueOf(before), holder);
	}

	/**
	 * 5단계. 순번을 {@code max(Redis 순번, Stream 마지막 순번, DB 마지막 순번 + 여유값)} 이상으로 올린다. 이미 크면 그대로 둔다.
	 * 여유값은 DB·Stream의 큰 값에만 더하므로 다시 실행해도 더 올라가지 않는다.
	 */
	public Change restoreSeq(long roomId, long margin) {
		requirePaused(roomId);
		if (margin < 0) {
			throw new IllegalArgumentException("여유값은 0 이상이어야 합니다.");
		}
		var tail = streamTail(roomId);
		long streamSeq = tail == null || tail.seq() == null ? 0 : tail.seq();
		long storedSeq = database.findStoredTail(roomId).map(StoredTail::chatSeq).orElse(0L);
		long target = Math.max(streamSeq, storedSeq) + margin;
		List<?> result = redis.execute(RAISE_SEQ, List.of(ChatKeys.seq(roomId)), Long.toString(target));
		return new Change("restore-seq", String.valueOf(result.get(0)), String.valueOf(result.get(1)));
	}

	/**
	 * 6단계. Stream의 마지막 발급 ID를 Persister 커서 이상으로 올린다. Stream이 없으면 분류기 Consumer Group과 함께 만든다.
	 * 이후 접수되는 채팅의 ID가 이미 저장된 채팅보다 커져 Persister가 놓치지 않는다.
	 */
	public Change restoreStreamId(long roomId) {
		requirePaused(roomId);
		String cursor = database.findCursor(roomId).map(Cursor::lastStreamId).orElse("0-0");
		List<?> result = redis.execute(RAISE_STREAM_ID, List.of(ChatKeys.chat(roomId)), cursor, CLASSIFIER_GROUP);
		return new Change("restore-stream-id", result.get(0) + " " + result.get(1), String.valueOf(result.get(2)));
	}

	/** 7단계. 복구 도구가 잡은 임대만 지워 Persister가 다시 맡게 한다. */
	public Change startPersister(long roomId) {
		requireRoom(roomId);
		String before = redis.opsForValue().get(PersisterLease.key(roomId));
		redis.execute(RELEASE_RECOVERY_LEASE, List.of(PersisterLease.key(roomId)), RECOVERY_LEASE_PREFIX);
		return new Change("start-persister", String.valueOf(before),
			String.valueOf(redis.opsForValue().get(PersisterLease.key(roomId))));
	}

	/** 10단계. 접수를 다시 받는다. Persister를 먼저 다시 시작해야 한다. */
	public Change resumeRoom(long roomId) {
		requireRoom(roomId);
		String holder = redis.opsForValue().get(PersisterLease.key(roomId));
		if (holder != null && holder.startsWith(RECOVERY_LEASE_PREFIX)) {
			throw new IllegalStateException("Persister가 멈춰 있습니다. start-persister를 먼저 실행하세요.");
		}
		boolean before = Boolean.TRUE.equals(redis.hasKey(ChatKeys.paused(roomId)));
		redis.delete(ChatKeys.paused(roomId));
		return new Change("resume", before ? "paused" : "accepting", "accepting");
	}

	private StreamTail streamTail(long roomId) {
		var records = redis.opsForStream().reverseRange(ChatKeys.chat(roomId), Range.unbounded(),
			Limit.limit().count(1));
		if (records == null || records.isEmpty()) {
			return null;
		}
		var last = records.getFirst();
		Object seq = last.getValue().get("seq");
		Object acceptedAt = last.getValue().get("acceptedAt");
		return new StreamTail(last.getId().getValue(), seq == null ? null : Long.valueOf(seq.toString()),
			acceptedAt == null ? null : acceptedAt.toString());
	}

	private void requireRoom(long roomId) {
		if (!database.roomExists(roomId)) {
			throw new IllegalArgumentException("행사가 없습니다. roomId=" + roomId);
		}
	}

	private void requirePaused(long roomId) {
		requireRoom(roomId);
		if (!Boolean.TRUE.equals(redis.hasKey(ChatKeys.paused(roomId)))) {
			throw new IllegalStateException("접수가 멈춰 있지 않습니다. pause-room을 먼저 실행하세요.");
		}
	}

	private static void sleep(Duration duration) {
		try {
			Thread.sleep(duration);
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Persister 정지 대기가 중단되었습니다.", ex);
		}
	}

	private record StreamTail(String id, Long seq, String acceptedAt) {
	}

	/** 한 단계의 결과. 운영 기록에 남긴다. */
	public record Change(String step, String before, String after) {
	}

	/**
	 * @param streamLastAcceptedAt Stream 마지막 채팅의 접수 시각(epoch 마이크로초)
	 * @param persisterLease 임대 보유자. {@code recovery:}로 시작하면 복구 도구가 멈춰 둔 상태다.
	 */
	public record RoomSnapshot(long roomId, String redisSeq, String streamLastId, Long streamLastSeq,
		String streamLastAcceptedAt, Long storedLastSeq, String storedLastReceivedAt, String cursorStreamId,
		Long cursorChatSeq, String persisterLease, boolean paused, boolean ended) {
	}
}
