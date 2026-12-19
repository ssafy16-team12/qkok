package com.team12.platform.giveaway.service;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.team12.platform.giveaway.repository.GiveawayRepository;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * 경품 준비(PRIZE-01). 선착순은 시작 전 준비 상태({@code SCHEDULED})로 만들고 시작 시각({@code opens_at})은 두지 않는다.
 * 랜덤 경품 생성(PRIZE-03)은 같은 API에 이어서 추가한다.
 */
@Service
@Profile("api")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class GiveawayService {
	static final String FIRST_COME = "FIRST_COME";
	static final int MAX_PRIZE_NAME_LENGTH = 100;

	private final GiveawayRepository giveaways;

	/**
	 * @throws com.team12.platform.common.exception.ApiException 입력 오류 400, 행사 없음 404, 호스트 아님 403,
	 *     진행 중이 아닌 행사 409 {@code INVALID_STATE}, 준비·진행 중 선착순이 있으면 409 {@code ACTIVE_FIRST_COME_EXISTS}
	 */
	@Transactional
	public PreparedGiveaway prepare(long userId, long roomId, String type, String prizeName, Integer capacity) {
		if (!FIRST_COME.equals(type)) {
			throw GiveawayErrors.validation("type");
		}
		String name = prizeName == null ? "" : prizeName.strip();
		if (name.isEmpty() || name.codePointCount(0, name.length()) > MAX_PRIZE_NAME_LENGTH) {
			throw GiveawayErrors.validation("prizeName");
		}
		if (capacity == null || capacity < 1) {
			throw GiveawayErrors.validation("capacity");
		}

		var room = giveaways.lockRoomForGiveaway(roomId).orElseThrow(GiveawayErrors::notFound);
		if (room.hostId() != userId) {
			throw GiveawayErrors.notEventHost();
		}
		if (!"LIVE".equals(room.status())) {
			throw GiveawayErrors.invalidState("진행 중인 행사에서만 경품을 준비할 수 있습니다.");
		}
		long id = giveaways.insertScheduledFirstCome(roomId, name, capacity)
			.orElseThrow(GiveawayErrors::activeFirstComeExists);
		return new PreparedGiveaway(id, "SCHEDULED");
	}

	public record PreparedGiveaway(long id, String status) {
	}
}
