package com.team12.platform.ops;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import com.team12.platform.giveaway.service.GiveawayRecoveryService;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Redis 기계 장애 런북(OPS-02, SPEC 10.1·16.12)을 한 단계씩 실행하는 관리 명령. 호스트 화면에는 노출하지 않는다.
 *
 * <pre>
 * java -jar app.jar --spring.profiles.active=redis-recovery --spring.main.web-application-type=none \
 *   --command=pause-room --room-id=42
 * </pre>
 *
 * <p>명령: {@code inspect}, {@code pause-room}, {@code stop-persister}, {@code restore-seq}, {@code restore-stream-id},
 * {@code start-persister}, {@code reopen-random-giveaway}, {@code create-replacement-giveaway}, {@code resume}.
 * 각 단계는 이전 값과 새 값을 로그로 남기고, 실패하면 0이 아닌 종료 코드로 끝난다. 절차는
 * {@code docs/design/ops-02-redis-recovery.md}.
 */
@Slf4j
@Component
@Profile("redis-recovery")
@ConditionalOnProperty(name = "qkok.redis-recovery.runner.enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class RedisRecoveryRunner implements ApplicationRunner {
	static final long DEFAULT_SEQ_MARGIN = 1_000;
	/** Persister 임대(3초)가 끊기고 진행 중 묶음 트랜잭션(최대 5초)이 끝날 때까지. */
	static final Duration DEFAULT_PERSISTER_GRACE = Duration.ofSeconds(8);

	private final Environment environment;
	private final ChatRecoveryService chats;
	private final GiveawayRecoveryService giveaways;

	@Override
	public void run(ApplicationArguments args) {
		if (environment.getActiveProfiles().length != 1
			|| !"none".equalsIgnoreCase(environment.getProperty("spring.main.web-application-type"))) {
			throw new IllegalStateException("복구는 redis-recovery 단독 프로필과 웹 서버 비활성화 설정이 필요합니다.");
		}
		String command = required(args, "command");
		Object result = switch (command) {
			case "inspect" -> chats.inspect(id(args, "room-id"));
			case "pause-room" -> chats.pauseRoom(id(args, "room-id"));
			case "stop-persister" -> chats.stopPersister(id(args, "room-id"),
				optional(args, "persister-grace") == null ? DEFAULT_PERSISTER_GRACE
					: DurationStyle.detectAndParse(optional(args, "persister-grace")));
			case "restore-seq" -> chats.restoreSeq(id(args, "room-id"),
				optional(args, "seq-margin") == null ? DEFAULT_SEQ_MARGIN : number(args, "seq-margin"));
			case "restore-stream-id" -> chats.restoreStreamId(id(args, "room-id"));
			case "start-persister" -> chats.startPersister(id(args, "room-id"));
			case "reopen-random-giveaway" -> giveaways.reopenRandom(id(args, "giveaway-id"));
			case "create-replacement-giveaway" -> giveaways.replaceFirstCome(id(args, "giveaway-id"));
			case "resume" -> chats.resumeRoom(id(args, "room-id"));
			default -> throw new IllegalArgumentException("알 수 없는 명령입니다: " + command);
		};
		log.info("Redis 장애 복구 command={} result={}", command, result);
	}

	private static long id(ApplicationArguments args, String name) {
		long value = number(args, name);
		if (value < 1) {
			throw new IllegalArgumentException("--" + name + "는 1 이상이어야 합니다.");
		}
		return value;
	}

	private static long number(ApplicationArguments args, String name) {
		try {
			return Long.parseLong(required(args, name));
		} catch (NumberFormatException ex) {
			throw new IllegalArgumentException("--" + name + "는 정수여야 합니다.", ex);
		}
	}

	private static String required(ApplicationArguments args, String name) {
		String value = optional(args, name);
		if (value == null || value.isBlank()) {
			throw new IllegalArgumentException("--" + name + "가 필요합니다.");
		}
		return value;
	}

	private static String optional(ApplicationArguments args, String name) {
		List<String> values = args.getOptionValues(name);
		return values == null || values.isEmpty() ? null : values.getLast();
	}
}
