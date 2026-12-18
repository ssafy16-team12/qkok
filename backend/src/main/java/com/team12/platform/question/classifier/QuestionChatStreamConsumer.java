package com.team12.platform.question.classifier;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.DataType;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.PendingMessages;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Component
@Profile("classifier")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Slf4j
class QuestionChatStreamConsumer {
	static final String GROUP = "classifier";
	private static final int BATCH_SIZE = 200;
	private static final int DELIVERIES_BEFORE_WARNING = 20;
	private static final Pattern ROOM_STREAM = Pattern.compile("room:\\{([1-9][0-9]{0,18})}:chat");
	private static final ScanOptions STREAM_SCAN = ScanOptions.scanOptions()
		.match("room:{*}:chat").type(DataType.STREAM).count(BATCH_SIZE).build();
	private static final RedisScript<Long> CREATE_GROUP = RedisScript.of("""
		if redis.call('EXISTS', KEYS[1]) == 0 then
			return 0
		end
		local result = redis.pcall('XGROUP', 'CREATE', KEYS[1], ARGV[1], '0-0')
		if type(result) == 'table' and result.err and not string.find(result.err, '^BUSYGROUP') then
			return result
		end
		return 1
		""", Long.class);

	private final StringRedisTemplate redis;
	private final StoredChatQuestionService questions;
	private final Consumer consumer = Consumer.from(GROUP, UUID.randomUUID().toString());

	Set<RoomStream> discoverRooms() {
		Set<RoomStream> rooms = new LinkedHashSet<>();
		try (var keys = redis.scan(STREAM_SCAN)) {
			keys.forEachRemaining(key -> {
				var match = ROOM_STREAM.matcher(key);
				if (match.matches()) {
					long id = positiveLong(match.group(1));
					if (id > 0) {
						rooms.add(new RoomStream(id, key));
					}
				}
			});
		}
		return rooms;
	}

	@Transactional(propagation = Propagation.NOT_SUPPORTED)
	void readNew(RoomStream room) {
		List<MapRecord<String, String, String>> records;
		try {
			records = read(room);
		} catch (DataAccessException exception) {
			if (!missingGroup(exception)) {
				throw exception;
			}
			Long created = redis.execute(CREATE_GROUP, List.of(room.key()), GROUP);
			if (!Long.valueOf(1).equals(created)) {
				return;
			}
			records = read(room);
		}
		registerAndAcknowledge(room, records, Set.of());
	}

	@Transactional(propagation = Propagation.NOT_SUPPORTED)
	String retryPending(RoomStream room, String after, Duration minIdle, boolean ownOnly) {
		Range<String> range = after == null ? Range.unbounded() : Range.rightUnbounded(Range.Bound.exclusive(after));
		var streams = redis.<String, String>opsForStream();
		PendingMessages pending;
		try {
			pending = ownOnly ? streams.pending(room.key(), consumer, range, BATCH_SIZE, minIdle)
				: streams.pending(room.key(), GROUP, range, BATCH_SIZE, minIdle);
		} catch (DataAccessException exception) {
			if (missingGroup(exception)) {
				return null;
			}
			throw exception;
		}
		if (pending.isEmpty()) {
			return null;
		}

		Set<RecordId> delayed = new LinkedHashSet<>();
		List<RecordId> ids = new ArrayList<>(pending.size());
		for (var message : pending) {
			ids.add(message.getId());
			if (message.getTotalDeliveryCount() == DELIVERIES_BEFORE_WARNING) {
				delayed.add(message.getId());
			}
		}
		var records = streams.claim(room.key(), GROUP, consumer.getName(), minIdle, ids.toArray(RecordId[]::new));
		registerAndAcknowledge(room, records, delayed);
		return pending.size() == BATCH_SIZE ? ids.getLast().getValue() : null;
	}

	@SuppressWarnings("unchecked") // Spring Data Redis의 StreamOffset 가변 인자
	private List<MapRecord<String, String, String>> read(RoomStream room) {
		return redis.<String, String>opsForStream()
			.read(consumer, StreamReadOptions.empty().count(BATCH_SIZE),
				StreamOffset.create(room.key(), ReadOffset.lastConsumed()));
	}

	private void registerAndAcknowledge(RoomStream room, List<MapRecord<String, String, String>> records,
		Set<RecordId> delayed) {
		List<RecordId> completed = new ArrayList<>();
		for (var record : records) {
			long sequence = positiveLong(record.getValue().get("seq"));
			if (sequence == 0) {
				log.warn("분류할 채팅 순번이 유효하지 않습니다. roomId={} streamId={}", room.id(), record.getId());
				completed.add(record.getId());
				continue;
			}
			try {
				if (questions.register(room.id(), sequence)) {
					completed.add(record.getId());
				} else if (delayed.contains(record.getId())) {
					log.warn("분류 대상 채팅 저장이 지연되고 있습니다. roomId={} streamId={}", room.id(), record.getId());
				}
			} catch (DataAccessException | TransactionException exception) {
				log.warn("질문 후보 저장을 재시도합니다. roomId={} streamId={} error={}",
					room.id(), record.getId(), exception.getClass().getSimpleName());
			}
		}
		if (!completed.isEmpty()) {
			redis.opsForStream().acknowledge(room.key(), GROUP, completed.toArray(RecordId[]::new));
		}
	}

	private static boolean missingGroup(DataAccessException exception) {
		String message = exception.getMostSpecificCause().getMessage();
		return message != null && message.startsWith("NOGROUP ");
	}

	private static long positiveLong(String value) {
		try {
			return Math.max(0, Long.parseLong(value));
		} catch (NumberFormatException exception) {
			return 0;
		}
	}

	record RoomStream(long id, String key) {
	}
}
