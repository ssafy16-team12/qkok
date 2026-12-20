package com.team12.platform.giveaway.service;

import org.springframework.context.annotation.Profile;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.Limit;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.team12.platform.chat.lua.ChatKeys;
import com.team12.platform.giveaway.event.GiveawayEvents;
import com.team12.platform.giveaway.repository.GiveawayRecoveryRepository;
import com.team12.platform.giveaway.repository.GiveawayRecoveryRepository.RecoveryGiveaway;
import com.team12.platform.persist.ChatPersistProgress;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * Redis 장애 뒤 경품 복구(OPS-02, SPEC 10.1 7·8단계, 16.12). 장애 전에 확정된 당첨·쿠폰 배정은 그대로 두고, 유실 구간 때문에
 * 공정하게 이어 갈 수 없는 진행 중 경품만 정리한다. 각 작업은 한 트랜잭션이며 다시 실행해도 같은 결과가 된다.
 */
@Service
@Profile("redis-recovery")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class GiveawayRecoveryService {
	private final GiveawayRecoveryRepository giveaways;
	private final ChatPersistProgress persistProgress;
	private final StringRedisTemplate redis;
	private final GiveawayEvents events;

	/**
	 * 랜덤 마감 무효(8단계). 마감 경계 앞의 채팅 일부가 유실되었을 수 있으므로, 추첨 전이면 {@code CLOSED → OPEN}으로 되돌리고
	 * 경계를 지운다. 호스트가 공지 후 다시 마감한다. 이미 추첨했으면 결과를 보존하고 거절한다.
	 */
	@Transactional
	public ReopenedRandom reopenRandom(long giveawayId) {
		var giveaway = lockWithLiveRoom(giveawayId);
		if (!"RANDOM".equals(giveaway.type())) {
			throw new IllegalStateException("랜덤 경품만 마감을 무효로 할 수 있습니다.");
		}
		if ("OPEN".equals(giveaway.status())) {
			return new ReopenedRandom(giveawayId, "OPEN", null, "OPEN");
		}
		if (!"CLOSED".equals(giveaway.status())) {
			throw new IllegalStateException("추첨 전(CLOSED) 랜덤 경품만 마감을 무효로 할 수 있습니다. status="
				+ giveaway.status());
		}
		if (giveaways.reopenRandom(giveawayId) != 1) {
			throw new IllegalStateException("잠근 랜덤 경품의 마감을 무효로 하지 못했습니다.");
		}
		events.reopened(giveaway.chatRoomId(), giveawayId);
		return new ReopenedRandom(giveawayId, "CLOSED", giveaway.cutoffSeq(), "OPEN");
	}

	/**
	 * 대체 선착순(7단계). 유실된 채팅의 순위는 되살릴 수 없으므로 진행 중이던 선착순을 닫고, 남은 자리(설정 정원 − 확정 당첨 수)로
	 * 준비 상태의 대체 경품을 만들어 유효한 미배정 쿠폰을 옮긴다. 같은 계열의 기존 당첨자는 대체 경품에서 다시 당첨되지 않는다.
	 * 호스트가 공지 후 대체 경품을 시작하며, 재고가 없으면 시작이 거절된다.
	 *
	 * <p>채팅 접수를 멈춘 상태({@code pause-room})에서, Persister가 남은 Stream을 모두 저장·판정한 뒤에만 실행한다(장애 전에
	 * 접수된 채팅의 당첨을 먼저 확정한다). 확인 직후 새 채팅이 접수되면 판정 전에 원래 경품이 닫히므로, 시작할 때와 커밋 직전에
	 * 접수 정지를 확인하고 그사이 재개되었으면 롤백한다. 다시 실행하면 같은 대체 경품을 쓰고, 준비 상태일 때만 남은 쿠폰을 더 옮긴다.
	 */
	@Transactional
	public Replacement replaceFirstCome(long giveawayId) {
		var original = lockWithLiveRoom(giveawayId);
		if (!"FIRST_COME".equals(original.type())) {
			throw new IllegalStateException("선착순 경품만 대체할 수 있습니다.");
		}
		if (!"OPEN".equals(original.status()) && !"CLOSED".equals(original.status())) {
			throw new IllegalStateException("시작한 선착순만 대체할 수 있습니다. status=" + original.status());
		}
		requireAcceptancePaused(original.chatRoomId());
		requirePersistedThroughStream(original.chatRoomId());
		String originalStatus = original.status();
		if ("OPEN".equals(originalStatus)) {
			if (giveaways.closeFirstCome(giveawayId) != 1) {
				throw new IllegalStateException("잠근 선착순 경품을 닫지 못했습니다.");
			}
			events.closed(original.chatRoomId(), giveawayId, original.winnerCount());
		}
		var existing = giveaways.lockReplacement(giveawayId);
		long replacementId;
		boolean created = existing.isEmpty();
		String replacementStatus;
		int capacity;
		if (existing.isPresent()) {
			replacementId = existing.get().id();
			replacementStatus = existing.get().status();
			capacity = existing.get().capacity();
		} else {
			capacity = original.capacity() - original.winnerCount();
			if (capacity <= 0) {
				requireAcceptancePaused(original.chatRoomId());
				return new Replacement(giveawayId, originalStatus, "CLOSED", null, false, 0, 0, 0);
			}
			replacementId = giveaways.insertReplacement(original, capacity)
				.orElseThrow(() -> new IllegalStateException("이 행사에 준비·진행 중인 다른 선착순이 있어 대체 경품을 만들 수 없습니다."));
			replacementStatus = "SCHEDULED";
			events.announced(original.chatRoomId(), replacementId, "FIRST_COME", original.prizeName(), capacity,
				"SCHEDULED");
		}
		int moved = "SCHEDULED".equals(replacementStatus) ? giveaways.moveAvailableCoupons(giveawayId, replacementId)
			: 0;
		// 원래 경품을 닫는 동안 접수가 다시 열렸다면 판정 전 채팅이 생겼을 수 있으므로 모두 되돌린다.
		requireAcceptancePaused(original.chatRoomId());
		return new Replacement(giveawayId, originalStatus, "CLOSED", replacementId, created, capacity, moved,
			giveaways.countAvailableCoupons(replacementId));
	}

	private RecoveryGiveaway lockWithLiveRoom(long giveawayId) {
		long roomId = giveaways.findRoomId(giveawayId)
			.orElseThrow(() -> new IllegalArgumentException("경품이 없습니다. giveawayId=" + giveawayId));
		String roomStatus = giveaways.lockRoomStatus(roomId);
		if (!"LIVE".equals(roomStatus)) {
			throw new IllegalStateException("진행 중(LIVE)인 행사의 경품만 복구합니다. roomStatus=" + roomStatus);
		}
		return giveaways.lock(giveawayId);
	}

	private void requireAcceptancePaused(long roomId) {
		if (!Boolean.TRUE.equals(redis.hasKey(ChatKeys.paused(roomId)))) {
			throw new IllegalStateException("채팅 접수가 멈춰 있지 않습니다. pause-room으로 접수를 멈춘 상태에서 실행하세요.");
		}
	}

	/** 접수를 멈춘 뒤라 Stream 끝은 더 늘지 않는다. 그 위치까지 Persister 커서가 왔는지 확인한다. */
	private void requirePersistedThroughStream(long roomId) {
		var last = redis.opsForStream().reverseRange(ChatKeys.chat(roomId), Range.unbounded(), Limit.limit().count(1));
		if (last == null || last.isEmpty()) {
			return;
		}
		String lastId = last.getFirst().getId().getValue();
		if (!persistProgress.hasPersistedThrough(roomId, lastId)) {
			throw new IllegalStateException("Persister가 남은 채팅을 아직 저장·판정하지 않았습니다. start-persister 후 "
				+ "Stream 끝(" + lastId + ")까지 저장되면 다시 실행하세요.");
		}
	}

	public record ReopenedRandom(long giveawayId, String before, Long clearedCutoffSeq, String after) {
	}

	/**
	 * @param replacementId 남은 자리가 없으면 null(원래 경품만 닫는다)
	 * @param movedCoupons 이번 실행에서 옮긴 쿠폰 수
	 * @param availableCoupons 대체 경품의 배정 가능 재고
	 */
	public record Replacement(long originalId, String originalBefore, String originalAfter, Long replacementId,
		boolean created, int capacity, int movedCoupons, int availableCoupons) {
	}
}
