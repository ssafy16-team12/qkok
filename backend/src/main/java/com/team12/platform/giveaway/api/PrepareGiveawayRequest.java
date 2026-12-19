package com.team12.platform.giveaway.api;

/**
 * @param type {@code FIRST_COME}(준비 상태로 생성) 또는 {@code RANDOM}(응모 중으로 생성)
 * @param prizeName 앞뒤 공백을 뺀 1~100자
 * @param capacity 1 이상의 설정 정원
 */
public record PrepareGiveawayRequest(String type, String prizeName, Integer capacity) {
}
