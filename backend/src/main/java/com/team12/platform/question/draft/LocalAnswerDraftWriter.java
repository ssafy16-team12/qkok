package com.team12.platform.question.draft;

import java.time.Duration;

/** local 프로필 대역. 외부 AI 없이 화면과 저장 흐름을 확인한다. */
class LocalAnswerDraftWriter implements AnswerDraftWriter {
	@Override
	public String model() {
		return "local";
	}

	@Override
	public String write(String eventTitle, String representativeQuestion, String instruction, Duration timeout) {
		return "[로컬 초안] \"" + representativeQuestion + "\"에 대한 답변입니다. [  ]";
	}
}
