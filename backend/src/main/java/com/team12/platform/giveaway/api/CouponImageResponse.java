package com.team12.platform.giveaway.api;

import java.net.URI;
import java.time.Instant;

/**
 * @param imageUrl 짧은 만료의 S3 서명 URL
 * @param expiresAt 쿠폰 자체의 사용 기한(없으면 null). 서명 URL의 만료 시각이 아니다.
 */
public record CouponImageResponse(URI imageUrl, Instant expiresAt) {
}
