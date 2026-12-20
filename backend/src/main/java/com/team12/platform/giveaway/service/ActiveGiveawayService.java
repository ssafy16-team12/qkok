package com.team12.platform.giveaway.service;

import java.time.OffsetDateTime;
import java.util.List;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.team12.platform.giveaway.repository.GiveawayRepository;
import com.team12.platform.giveaway.repository.GiveawayRepository.ActiveGiveawayRow;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@Service
@Profile("api")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class ActiveGiveawayService {
	private final GiveawayRepository giveaways;

	@Transactional(readOnly = true)
	public List<ActiveGiveaway> findByRoom(long roomId) {
		return giveaways.findActiveByRoom(roomId).stream().map(ActiveGiveaway::from).toList();
	}

	public record ActiveGiveaway(long id, String type, String prizeName, int capacity, int effectiveCapacity,
		int winnerCount, String status, OffsetDateTime opensAt) {
		private static ActiveGiveaway from(ActiveGiveawayRow row) {
			int limit = row.capacity();
			if (row.availableCount() != null) {
				limit = (int)Math.min(row.capacity(), row.winnerCount() + row.availableCount());
			}
			return new ActiveGiveaway(row.id(), row.type(), row.prizeName(), row.capacity(), limit,
				row.winnerCount(), row.status(), row.opensAt());
		}
	}
}
