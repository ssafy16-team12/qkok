package com.team12.platform.giveaway.api;

/**
 * @param type 이번 범위는 {@code FIRST_COME}만 받는다. {@code RANDOM}은 PRIZE-03에서 추가한다.
 * @param prizeName 앞뒤 공백을 뺀 1~100자
 * @param capacity 1 이상의 설정 정원
 */
public record PrepareGiveawayRequest(String type, String prizeName, Integer capacity) {
}
