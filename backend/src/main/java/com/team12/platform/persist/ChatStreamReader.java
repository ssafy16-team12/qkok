package com.team12.platform.persist;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.context.annotation.Profile;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.DataType;
import org.springframework.data.redis.connection.Limit;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import com.team12.platform.chat.lua.ChatKeys;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * 방 채팅 Stream을 Persister 커서 기준으로 읽는다. Consumer Group 없이 {@code XREAD}로 읽으므로 다른 소비자
 * (Chat Server 전파, 질문 분류)의 위치에 영향을 주지 않는다.
 */
@Component
@Profile("persister")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class ChatStreamReader {
	private static final Pattern ROOM_STREAM = Pattern.compile("room:\\{([1-9][0-9]{0,18})}:chat");
	private static final ScanOptions STREAM_SCAN = ScanOptions.scanOptions()
		.match("room:{*}:chat").type(DataType.STREAM).count(500).build();

	private final StringRedisTemplate redis;

	/**
	 * @return 방 ID → Stream의 마지막 레코드 ID. 비어 있는 Stream은 빠진다.
	 */
	public Map<Long, String> findLatestIds() {
		var latest = new LinkedHashMap<Long, String>();
		try (var keys = redis.scan(STREAM_SCAN)) {
			keys.forEachRemaining(key -> {
				var match = ROOM_STREAM.matcher(key);
				if (match.matches()) {
					long roomId = Long.parseLong(match.group(1));
					lastId(key).ifPresent(id -> latest.put(roomId, id));
				}
			});
		}
		return latest;
	}

	/**
	 * {@code after} 다음 레코드를 최대 {@code count}개 읽는다. 기다리지 않고 바로 반환한다.
	 */
	public List<StreamChatRecord> readAfter(long roomId, String after, int count) {
		List<MapRecord<String, String, String>> records = redis.<String, String>opsForStream()
			.read(StreamReadOptions.empty().count(count),
				StreamOffset.create(ChatKeys.chat(roomId), ReadOffset.from(after)));
		if (records == null) {
			return List.of();
		}
		var result = new ArrayList<StreamChatRecord>(records.size());
		for (var record : records) {
			result.add(new StreamChatRecord(record.getId().getValue(), record.getValue()));
		}
		return result;
	}

	private Optional<String> lastId(String key) {
		List<MapRecord<String, String, String>> last = redis.<String, String>opsForStream()
			.reverseRange(key, Range.unbounded(), Limit.limit().count(1));
		if (last == null || last.isEmpty()) {
			return Optional.empty();
		}
		return Optional.of(last.getFirst().getId().getValue());
	}

	public record StreamChatRecord(String id, Map<String, String> fields) {
	}
}
