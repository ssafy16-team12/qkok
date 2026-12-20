package com.team12.platform.chat.ws;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 연결 하나에만 보내는 개인 결과 주소. 클라이언트가 구독한 {@code /user/queue/events}를 Spring
 * (DefaultUserDestinationResolver)이 세션별로 바꾼 실제 주소다. {@code convertAndSendToUser}와 달리 그 세션이 이미
 * 닫혔어도 같은 계정의 다른 탭으로 넘어가지 않는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class PersonalDestinations {
	static String events(String sessionId) {
		return "/queue/events-user" + sessionId;
	}
}
