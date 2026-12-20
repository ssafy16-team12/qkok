package com.team12.platform.giveaway.api;

/**
 * @param cutoffSeq 마감 경계 채팅 순번. 이 순번까지 채팅한 사용자가 후보이며 추첨은 서버가 자동으로 진행한다.
 */
public record CloseGiveawayResponse(long id, String status, Long cutoffSeq) {
}
