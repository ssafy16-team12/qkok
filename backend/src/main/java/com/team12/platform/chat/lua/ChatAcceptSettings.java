package com.team12.platform.chat.lua;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 채팅 접수 Lua 설정(SPEC 18장).
 *
 * @param rateMax 사용자별 방 채팅 도배 제한 고정 창의 한도(초기값 5건, chat.rateLimit)
 * @param rateWindow 고정 창 길이(초기값 5초)
 * @param dedupTtl 같은 clientMsgId 재전송에 처음 결과를 돌려주는 기간(초기값 600초, chat.dedupTtl)
 */
@ConfigurationProperties("qkok.chat.accept")
public record ChatAcceptSettings(Integer rateMax, Duration rateWindow, Duration dedupTtl) {
	static final Duration CLIENT_RESEND_WINDOW = Duration.ofSeconds(60);

	public ChatAcceptSettings {
		rateMax = rateMax == null ? 5 : rateMax;
		rateWindow = rateWindow == null ? Duration.ofSeconds(5) : rateWindow;
		dedupTtl = dedupTtl == null ? Duration.ofSeconds(600) : dedupTtl;
		if (rateMax < 1 || rateWindow.toMillis() < 1) {
			throw new IllegalArgumentException("qkok.chat.accept의 한도는 1건 이상, 창은 1밀리초 이상이어야 합니다.");
		}
		// 클라이언트는 같은 clientMsgId로 최대 60초 재전송한다(SPEC 9.2). 그보다 짧으면 재전송이 새 채팅이 된다
		if (dedupTtl.compareTo(CLIENT_RESEND_WINDOW) < 0) {
			throw new IllegalArgumentException("qkok.chat.accept.dedup-ttl은 클라이언트 재전송 기간 60초 이상이어야 합니다.");
		}
	}
}
