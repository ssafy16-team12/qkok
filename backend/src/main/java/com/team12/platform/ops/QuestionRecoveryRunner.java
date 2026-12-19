package com.team12.platform.ops;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import com.team12.platform.question.classifier.StoredChatQuestionService;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
@Profile("question-recovery")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class QuestionRecoveryRunner implements ApplicationRunner {
	private final Environment environment;
	private final StoredChatQuestionService questions;

	@Override
	public void run(ApplicationArguments args) {
		if (environment.getActiveProfiles().length != 1
			|| !"none".equalsIgnoreCase(environment.getProperty("spring.main.web-application-type"))) {
			throw new IllegalStateException("복구는 question-recovery 단독 프로필과 웹 서버 비활성화 설정이 필요합니다.");
		}
		long roomId = requiredId(args, "room-id");
		long fromSeq = requiredId(args, "from-seq");
		long toSeq = requiredId(args, "to-seq");
		if (fromSeq > toSeq) {
			throw new IllegalArgumentException("시작 순번이 끝 순번보다 큽니다.");
		}

		long scanned = 0;
		long inserted = 0;
		long next = fromSeq;
		while (true) {
			var page = questions.recoverPage(roomId, next, toSeq);
			scanned += page.scanned();
			inserted += page.inserted();
			if (!page.hasMore(toSeq)) {
				break;
			}
			next = page.lastSeq() + 1;
		}
		log.info("질문 후보 복구 완료 roomId={} fromSeq={} toSeq={} scanned={} inserted={}",
			roomId, fromSeq, toSeq, scanned, inserted);
	}

	private static long requiredId(ApplicationArguments args, String name) {
		var values = args.getOptionValues(name);
		if (values != null && values.size() == 1) {
			try {
				long value = Long.parseLong(values.getFirst());
				if (value > 0) {
					return value;
				}
			} catch (NumberFormatException exception) {
				// 입력값을 로그에 남기지 않는다.
			}
		}
		throw new IllegalArgumentException("--" + name + "에 양의 정수를 하나 지정해 주세요.");
	}
}
