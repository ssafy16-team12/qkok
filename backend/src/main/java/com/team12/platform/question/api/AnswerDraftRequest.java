package com.team12.platform.question.api;

import org.jspecify.annotations.Nullable;

/** 호스트 지시문. 비우면 기본 지시로 초안을 만든다. */
record AnswerDraftRequest(@Nullable String instruction) {
}
