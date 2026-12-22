package com.team12.platform.question.draft;

import java.time.Duration;

/** 마스킹된 맥락과 지시문으로 답변 초안을 만든다. 실패하면 {@link AnswerDraftWriter.Failure}를 던진다. */
interface AnswerDraftWriter {
	String model();

	String write(String eventTitle, String representativeQuestion, String instruction, Duration timeout);

	final class Failure extends RuntimeException {
		private final boolean timedOut;

		Failure(boolean timedOut) {
			super(timedOut ? "AI 응답 시간이 초과됐습니다." : "AI를 사용할 수 없습니다.");
			this.timedOut = timedOut;
		}

		boolean timedOut() {
			return timedOut;
		}
	}
}
