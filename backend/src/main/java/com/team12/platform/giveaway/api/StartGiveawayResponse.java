package com.team12.platform.giveaway.api;

import java.time.OffsetDateTime;

/**
 * @param opensAt 선착순 시작 경계. 이 시각 이후 접수된 채팅만 응모로 판정한다.
 */
public record StartGiveawayResponse(long id, String status, OffsetDateTime opensAt) {
}
