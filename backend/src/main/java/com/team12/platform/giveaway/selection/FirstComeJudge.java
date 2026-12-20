package com.team12.platform.giveaway.selection;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import com.team12.platform.giveaway.event.GiveawayEvents;
import com.team12.platform.giveaway.repository.CouponAwardRepository;
import com.team12.platform.giveaway.repository.FirstComeJudgeRepository;
import com.team12.platform.giveaway.repository.FirstComeJudgeRepository.ActiveFirstCome;
import com.team12.platform.persist.PersistedChat;
import com.team12.platform.persist.PersistedChatHandler;
import com.team12.platform.persist.RetryableBatchException;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * 선착순 당첨자 선정(PRIZE-07, SPEC 16.3). Persister가 채팅 묶음을 저장하는 트랜잭션 안에서 호출된다.
 *
 * <p>시작 경계(순번) 이후 접수된 채팅을 접수 순서로 보고, 호스트와 같은 계열(장애 뒤 대체 경품 포함)의 기존 당첨자를 빼고,
 * 계정당 한 번만 센다.
 * {@code min(정원 − 당첨 수, 배정 가능 쿠폰 수)}까지 당첨과 쿠폰 지급을 함께 확정하고, 상한에 도달하거나 재고가 없으면 마감한다.
 * 실패하면 예외로 채팅 저장·커서 갱신과 함께 롤백되어 같은 묶음을 다시 판정한다.
 */
@Component
@Profile("persister")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class FirstComeJudge implements PersistedChatHandler {
	private final FirstComeJudgeRepository judge;
	private final CouponAwardRepository coupons;
	private final CouponAwardService awards;
	private final GiveawayEvents events;

	@Override
	public void onPersisted(long roomId, List<PersistedChat> chats) {
		var giveaway = judge.lockActive(roomId).orElse(null);
		if (giveaway == null || !"OPEN".equals(giveaway.status())) {
			return;
		}
		long hostId = judge.findHostId(roomId);
		var entrants = new LinkedHashSet<Long>();
		for (var chat : chats) {
			if (afterStart(chat, giveaway) && chat.userId() != hostId) {
				entrants.add(chat.userId());
			}
		}
		entrants.removeAll(judge.findLineageWinners(giveaway.lineageId(), entrants));

		int available = coupons.countAvailable(giveaway.id());
		int remaining = Math.min(giveaway.capacity() - giveaway.winnerCount(), available);
		var winners = new ArrayList<>(entrants).subList(0, Math.max(0, Math.min(remaining, entrants.size())));
		for (int i = 0; i < winners.size(); i++) {
			awards.award(roomId, giveaway.id(), winners.get(i), giveaway.winnerCount() + i + 1);
		}
		int awarded = winners.size();
		boolean close = giveaway.winnerCount() + awarded >= giveaway.capacity() || available - awarded <= 0;
		if ((awarded > 0 || close) && judge.finishBatch(giveaway.id(), awarded, close) != 1) {
			throw new RetryableBatchException("선착순 당첨 수를 갱신하지 못했습니다.");
		}
		if (close) {
			events.closed(roomId, giveaway.id(), giveaway.winnerCount() + awarded);
		}
	}

	/**
	 * 시작 순간의 채팅 순번보다 큰 채팅만 응모다. 순번은 접수 Lua가 원자적으로 올리므로 같은 마이크로초에 접수된 채팅도
	 * 실제 접수 순서로 나뉜다. 순번이 없는 이전 데이터만 시각으로 비교한다.
	 */
	private static boolean afterStart(PersistedChat chat, ActiveFirstCome giveaway) {
		if (giveaway.opensSeq() != null) {
			return chat.seq() > giveaway.opensSeq();
		}
		return !chat.acceptedAt().isBefore(giveaway.opensAt().toInstant());
	}
}
