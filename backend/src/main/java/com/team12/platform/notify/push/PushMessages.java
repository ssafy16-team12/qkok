package com.team12.platform.notify.push;

import java.util.HashMap;
import java.util.Map;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 알림 종류별 기기 표시 문구(SPEC 8.3 알림 종류별 내용). 쿠폰 정보와 개인정보는 담지 않는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class PushMessages {

	static byte[] toPushBody(JsonMapper json, long notificationId, String type, String payloadJson) {
		JsonNode payload = json.readTree(payloadJson == null ? "{}" : payloadJson);
		Map<String, Object> message = switch (type) {
			// 대표 질문은 사용자가 쓴 원문이라 연락처 같은 개인정보가 있을 수 있어 기기 알림에는 넣지 않는다
			case "ANSWER_STARTED" -> Map.of("title", "질문에 답변을 시작해요",
				"body", "내 질문에 답변을 시작했어요. 눌러서 확인하세요", "url", "/events/" + text(payload, "eventId"));
			case "WON" -> Map.of("title", "당첨됐어요",
				"body", text(payload, "prizeName") + " 당첨! 눌러서 확인하세요", "url", "/me/wins");
			case "COUPON_ASSIGNED" -> Map.of("title", "기프티콘이 지급됐어요",
				"body", "내 당첨에서 확인하세요", "url", "/me/wins");
			default -> throw new IllegalArgumentException("알 수 없는 알림 종류: " + type);
		};
		var withTag = new HashMap<>(message);
		withTag.put("tag", String.valueOf(notificationId));
		return json.writeValueAsBytes(withTag);
	}

	private static String text(JsonNode payload, String field) {
		JsonNode value = payload.get(field);
		return value == null || value.isNull() ? "" : value.asString();
	}
}
