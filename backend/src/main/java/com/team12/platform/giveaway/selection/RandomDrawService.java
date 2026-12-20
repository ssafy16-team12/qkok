package com.team12.platform.giveaway.selection;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.team12.platform.giveaway.event.GiveawayEvents;
import com.team12.platform.giveaway.repository.CouponAwardRepository;
import com.team12.platform.giveaway.repository.RandomDrawRepository;
import com.team12.platform.persist.ChatPersistProgress;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * 랜덤 당첨자 선정(PRIZE-09, SPEC 16.4). 마감 경계까지 채팅 저장이 끝난 뒤(PRIZE-11) 후보를 고정하고
 * {@code min(정원, 후보 수, 배정 가능 쿠폰 수)}명을 SecureRandom으로 뽑아 당첨·쿠폰 지급·알림을 한 트랜잭션에 확정한다.
 * 실패하면 후보 스냅샷과 부분 당첨이 함께 롤백된다.
 */
@Service
@Profile("persister")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class RandomDrawService {
	private final RandomDrawRepository draws;
	private final CouponAwardRepository coupons;
	private final CouponAwardService awards;
	private final ChatPersistProgress persistProgress;
	private final GiveawayEvents events;
	private final SecureRandom random = new SecureRandom();

	@Transactional
	public Outcome draw(long giveawayId) {
		var target = draws.lock(giveawayId).orElse(null);
		if (target == null || !"RANDOM".equals(target.type())) {
			return Outcome.SKIPPED;
		}
		if ("DRAWN".equals(target.status())) {
			return Outcome.ALREADY_DRAWN;
		}
		if (!"CLOSED".equals(target.status())) {
			return Outcome.SKIPPED;
		}
		// 잠금 아래에서 이 행의 경계로 다시 확인한다(마감 무효 후 재마감으로 경계가 바뀌었을 수 있다).
		if (!persistProgress.hasPersistedThrough(target.chatRoomId(), target.cutoffStreamId())) {
			return Outcome.NOT_READY;
		}

		var pool = new ArrayList<>(draws.snapshotEntries(giveawayId, target.chatRoomId(), target.cutoffSeq()));
		int winners = Math.min(target.capacity(), Math.min(pool.size(), coupons.countAvailable(giveawayId)));
		Collections.shuffle(pool, random);
		for (int rank = 1; rank <= winners; rank++) {
			awards.award(target.chatRoomId(), giveawayId, pool.get(rank - 1), rank);
		}
		if (draws.markDrawn(giveawayId, winners) != 1) {
			throw new IllegalStateException("랜덤 추첨 결과를 확정하지 못했습니다.");
		}
		events.drawn(target.chatRoomId(), giveawayId, winners);
		return Outcome.DRAWN;
	}

	public enum Outcome {
		DRAWN,
		ALREADY_DRAWN,
		/** 마감 경계까지 채팅 저장이 끝나지 않았다. 다음 주기에 다시 시도한다. */
		NOT_READY,
		/** 랜덤이 아니거나 마감 상태가 아니다(취소, 마감 무효 등). */
		SKIPPED
	}
}
