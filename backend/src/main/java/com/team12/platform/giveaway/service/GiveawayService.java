package com.team12.platform.giveaway.service;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.function.Supplier;

import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.team12.platform.giveaway.event.GiveawayEvents;
import com.team12.platform.giveaway.repository.ChatBoundaryReader;
import com.team12.platform.giveaway.repository.GiveawayRepository;
import com.team12.platform.giveaway.repository.GiveawayRepository.GiveawayCard;
import com.team12.platform.giveaway.repository.GiveawayRepository.LockedGiveaway;
import com.team12.platform.room.service.RoomParticipationException;
import com.team12.platform.room.service.RoomParticipationService;
import com.team12.platform.room.service.RoomParticipationService.Role;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * 경품 생성(PRIZE-01·03), 선착순 시작(PRIZE-02), 랜덤 마감(PRIZE-08), 경품 카드 조회(PRIZE-04).
 *
 * <p>경품 생성. 선착순은 시작 전 준비 상태({@code SCHEDULED})로 만들고 시작 시각({@code opens_at})은
 * 두지 않는다. 방당 준비·진행 중 선착순은 하나다. 랜덤은 만들 때부터 응모를 받는 {@code OPEN}이며 여러 개를 만들 수 있다.
 */
@Service
@Profile("api")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class GiveawayService {
	static final String FIRST_COME = "FIRST_COME";
	static final String RANDOM = "RANDOM";
	static final int MAX_PRIZE_NAME_LENGTH = 100;

	private final GiveawayRepository giveaways;
	private final ChatBoundaryReader chatBoundary;
	private final RoomParticipationService participation;
	private final GiveawayEvents events;

	/**
	 * @param type {@code FIRST_COME} 또는 {@code RANDOM}
	 * @throws com.team12.platform.common.exception.ApiException 입력 오류 400, 행사 없음 404, 호스트 아님 403,
	 *     진행 중이 아닌 행사 409 {@code INVALID_STATE}, 준비·진행 중 선착순이 있는데 선착순을 만들면
	 *     409 {@code ACTIVE_FIRST_COME_EXISTS}
	 */
	@Transactional
	public PreparedGiveaway prepare(long userId, long roomId, String type, String prizeName, Integer capacity) {
		if (!FIRST_COME.equals(type) && !RANDOM.equals(type)) {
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
		if (RANDOM.equals(type)) {
			long id = giveaways.insertOpenRandom(roomId, name, capacity);
			events.announced(roomId, id, RANDOM, name, capacity, "OPEN");
			return new PreparedGiveaway(id, "OPEN");
		}
		long id = giveaways.insertScheduledFirstCome(roomId, name, capacity)
			.orElseThrow(GiveawayErrors::activeFirstComeExists);
		events.announced(roomId, id, FIRST_COME, name, capacity, "SCHEDULED");
		return new PreparedGiveaway(id, "SCHEDULED");
	}

	/**
	 * 선착순 즉시 시작(PRIZE-02). 행사 → 경품 순서로 잠그고, 배정할 쿠폰이 있을 때만 Redis 시각과 같은 순간의 채팅 순번을
	 * 시작 경계로 기록해 {@code OPEN}으로 바꾼다. 경품 행을 잠근 뒤 시각을 읽으므로, 이 경품을 먼저 판정한 Persister 묶음의 채팅은 모두 경계
	 * 이전이 되고 이후 묶음은 시작이 커밋된 뒤에 판정한다. 이미 시작했으면 저장된 경계를 그대로 돌려준다.
	 *
	 * @throws com.team12.platform.common.exception.ApiException 경품 없음 404, 호스트 아님 403, 진행 중이 아닌 행사나
	 *     선착순이 아닌 경품·이미 끝난 경품 409 {@code INVALID_STATE}, 재고 없음 409 {@code NO_AVAILABLE_COUPON},
	 *     Redis 경계 확인 실패 503
	 */
	@Transactional
	public StartedGiveaway start(long userId, long giveawayId) {
		var giveaway = lockWithRoom(userId, giveawayId, "시작");
		if (!FIRST_COME.equals(giveaway.type())) {
			throw GiveawayErrors.invalidState("선착순 경품만 시작할 수 있습니다.");
		}
		if ("OPEN".equals(giveaway.status())) {
			return new StartedGiveaway(giveaway.id(), "OPEN", giveaway.opensAt());
		}
		if (!"SCHEDULED".equals(giveaway.status())) {
			throw GiveawayErrors.invalidState("준비 중인 선착순 경품만 시작할 수 있습니다.");
		}
		if (giveaways.countAvailableCoupons(giveawayId) == 0) {
			throw GiveawayErrors.noAvailableCoupon();
		}
		var boundary = readBoundary(() -> chatBoundary.readStart(giveaway.chatRoomId()));
		giveaways.markOpened(giveawayId, boundary.opensAt(), boundary.seq());
		events.opened(giveaway.chatRoomId(), giveawayId, boundary.opensAt());
		return new StartedGiveaway(giveawayId, "OPEN", boundary.opensAt());
	}

	/**
	 * 랜덤 응모 마감(PRIZE-08). 경품 행을 잠근 뒤 Redis에서 현재 순번과 Stream 위치를 함께 읽어 경계로 고정하고
	 * {@code CLOSED}로 바꾼다. 이후 접수되는 채팅은 순번이 경계보다 커서 후보에서 빠진다. 이미 마감했으면 같은 경계를 돌려준다.
	 *
	 * @throws com.team12.platform.common.exception.ApiException 경품 없음 404, 호스트 아님 403, 진행 중이 아닌 행사나
	 *     랜덤이 아닌 경품·취소된 경품 409 {@code INVALID_STATE}, Redis 경계 확인 실패 503
	 */
	@Transactional
	public ClosedGiveaway close(long userId, long giveawayId) {
		var giveaway = lockWithRoom(userId, giveawayId, "마감");
		if (!RANDOM.equals(giveaway.type())) {
			throw GiveawayErrors.invalidState("랜덤 경품만 마감할 수 있습니다.");
		}
		if ("CLOSED".equals(giveaway.status()) || "DRAWN".equals(giveaway.status())) {
			return new ClosedGiveaway(giveaway.id(), giveaway.status(), giveaway.cutoffSeq());
		}
		if (!"OPEN".equals(giveaway.status())) {
			throw GiveawayErrors.invalidState("응모 중인 랜덤 경품만 마감할 수 있습니다.");
		}
		var cutoff = readBoundary(() -> chatBoundary.readCutoff(giveaway.chatRoomId()));
		giveaways.markClosed(giveawayId, cutoff.seq(), cutoff.streamId());
		events.closed(giveaway.chatRoomId(), giveawayId, 0);
		return new ClosedGiveaway(giveawayId, "CLOSED", cutoff.seq());
	}

	/**
	 * 행사의 경품 카드(PRIZE-04). 호스트와 입장한 참여자가 볼 수 있다. 배정할 수 있는 쿠폰 수와 실제 시작 시각은
	 * 호스트에게만 준다.
	 *
	 * @throws com.team12.platform.common.exception.ApiException 행사 없음 404, 입장하지 않음 403 {@code NOT_JOINED}
	 */
	@Transactional(readOnly = true)
	public List<GiveawayCardView> findCards(long userId, long roomId) {
		Role role;
		try {
			role = participation.findJoinedRoom(roomId, userId).myRole();
		} catch (RoomParticipationException ex) {
			throw ex.reason() == RoomParticipationException.Reason.NOT_JOINED
				? GiveawayErrors.notJoined()
				: GiveawayErrors.notFound();
		}
		boolean host = role == Role.HOST;
		return giveaways.findCards(roomId).stream().map(card -> GiveawayCardView.of(card, host)).toList();
	}

	private LockedGiveaway lockWithRoom(long userId, long giveawayId, String action) {
		long roomId = giveaways.findRoomId(giveawayId).orElseThrow(GiveawayErrors::notFound);
		var room = giveaways.lockRoomForGiveaway(roomId).orElseThrow(GiveawayErrors::notFound);
		if (room.hostId() != userId) {
			throw GiveawayErrors.notEventHostFor(action);
		}
		if (!"LIVE".equals(room.status())) {
			throw GiveawayErrors.invalidState("진행 중인 행사에서만 경품을 " + action + "할 수 있습니다.");
		}
		return giveaways.lock(giveawayId).orElseThrow(GiveawayErrors::notFound);
	}

	private static <T> T readBoundary(Supplier<T> reader) {
		try {
			return reader.get();
		} catch (DataAccessException | IllegalStateException ex) {
			throw GiveawayErrors.chatBoundaryUnavailable();
		}
	}

	public record StartedGiveaway(long id, String status, OffsetDateTime opensAt) {
	}

	public record ClosedGiveaway(long id, String status, Long cutoffSeq) {
	}

	/**
	 * @param effectiveCapacity 확정된 당첨 상한. 선착순은 시작 뒤 {@code min(정원, 당첨 수 + 배정 가능 쿠폰 수)}, 랜덤은 추첨 뒤
	 *     실제 당첨 수. 확정 전에는 null
	 * @param availableCoupons 호스트에게만 제공
	 * @param opensAt 선착순 실제 시작 시각. 호스트에게만 제공
	 */
	public record GiveawayCardView(long id, String type, String prizeName, int capacity, Integer effectiveCapacity,
		int winnerCount, String status, Integer availableCoupons, OffsetDateTime opensAt) {
		static GiveawayCardView of(GiveawayCard card, boolean host) {
			return new GiveawayCardView(card.id(), card.type(), card.prizeName(), card.capacity(),
				effectiveCapacity(card), card.winnerCount(), card.status(), host ? card.availableCoupons() : null,
				host ? card.opensAt() : null);
		}

		private static Integer effectiveCapacity(GiveawayCard card) {
			return switch (card.status()) {
				case "OPEN", "CLOSED" -> FIRST_COME.equals(card.type())
					? Math.min(card.capacity(), card.winnerCount() + card.availableCoupons())
					: null;
				case "DRAWN" -> card.winnerCount();
				default -> null;
			};
		}
	}

	public record PreparedGiveaway(long id, String status) {
	}
}
