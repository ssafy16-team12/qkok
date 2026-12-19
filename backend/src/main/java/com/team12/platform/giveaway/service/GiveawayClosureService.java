package com.team12.platform.giveaway.service;

import java.time.OffsetDateTime;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.team12.platform.giveaway.repository.GiveawayClosureRepository;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@Service
@Profile("api")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class GiveawayClosureService {
	private final GiveawayClosureRepository giveaways;

	@Transactional(propagation = Propagation.MANDATORY)
	public void cancelActive(long roomId, OffsetDateTime endedAt) {
		giveaways.cancelActive(roomId, endedAt);
	}
}
