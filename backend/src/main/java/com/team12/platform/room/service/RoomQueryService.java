package com.team12.platform.room.service;

import java.util.Optional;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import com.team12.platform.room.repository.RoomQueryRepository;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@Service
@Profile({"api", "chat"})
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class RoomQueryService {
	private final RoomQueryRepository repository;

	public Optional<RoomParticipant> findParticipant(long roomId, long userId) {
		return repository.findParticipantNickname(roomId, userId).map(RoomParticipant::new);
	}

	public Optional<RoomStatus> findStatus(long roomId) {
		return repository.findStatus(roomId).map(RoomStatus::valueOf);
	}
}
