package com.team12.platform.room.service;

import java.util.Optional;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import com.team12.platform.room.repository.RoomRepository;
import com.team12.platform.room.repository.RoomRepository.RoomSummary;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@Service
@Profile("api")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class RoomLookupService {
	private final RoomRepository repository;

	public Optional<RoomSummary> findByJoinCode(String joinCode) {
		return repository.findByJoinCode(joinCode);
	}
}
