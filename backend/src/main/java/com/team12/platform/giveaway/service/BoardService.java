package com.team12.platform.giveaway.service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import com.team12.platform.giveaway.coupon.WinnerNameMask;
import com.team12.platform.giveaway.repository.BoardRepository;
import com.team12.platform.giveaway.repository.BoardRepository.BoardRow;
import com.team12.platform.room.service.RoomParticipationException;
import com.team12.platform.room.service.RoomParticipationService;

/**
 * 행사 참여자 현황판(RES-01). 해당 행사 호스트와 입장한 참여자가 경품별 당첨자(마스킹)와 지급·수령 상태를 본다(SPEC 3.3).
 * 행사가 끝난 뒤에도 기간 제한 없이 볼 수 있다.
 *
 * <p>입장 권한은 매 요청 DB로 확인하고(SPEC 15장), 현황판 내용만 방별로 짧게 캐시한다(RES-02).
 */
@Service
@Profile("api")
public class BoardService {
	private final RoomParticipationService participation;
	private final BoardRepository boards;
	private final BoardCache<Board> cache;

	BoardService(RoomParticipationService participation, BoardRepository boards,
		@Value("${qkok.board.cache-ttl:1s}")
		Duration cacheTtl) {
		this.participation = participation;
		this.boards = boards;
		this.cache = new BoardCache<>(cacheTtl, System::nanoTime);
	}

	/**
	 * @throws com.team12.platform.common.exception.ApiException 행사 없음 404, 입장하지 않음 403 {@code NOT_JOINED}
	 */
	public Board findBoard(long userId, long roomId) {
		try {
			participation.findJoinedRoom(roomId, userId);
		} catch (RoomParticipationException ex) {
			throw ex.reason() == RoomParticipationException.Reason.NOT_JOINED
				? GiveawayErrors.notJoined()
				: GiveawayErrors.notFound();
		}
		return cache.get(roomId, this::load);
	}

	private Board load(long roomId) {
		var giveaways = new LinkedHashMap<Long, BoardGiveaway>();
		for (BoardRow row : boards.findBoard(roomId)) {
			var giveaway = giveaways.computeIfAbsent(row.giveawayId(), id -> new BoardGiveaway(id, row.prizeName(),
				row.type(), row.giveawayStatus(), new ArrayList<>()));
			if (row.winRank() != null) {
				giveaway.winners().add(new BoardWinner(WinnerNameMask.mask(row.nickname()),
					deliveryStatus(row.winnerStatus()), claimStatus(row.winnerStatus())));
			}
		}
		return new Board(giveaways.values().stream()
			.map(giveaway -> new BoardGiveaway(giveaway.giveawayId(), giveaway.prizeName(), giveaway.type(),
				giveaway.status(), List.copyOf(giveaway.winners())))
			.toList());
	}

	/** [MVP] 당첨은 쿠폰과 함께만 확정되므로 지급 완료다. 지급 대기({@code COUPON_PENDING})는 추후 구현이다. */
	private static String deliveryStatus(String winnerStatus) {
		return "COUPON_PENDING".equals(winnerStatus) ? "PENDING" : "DELIVERED";
	}

	private static String claimStatus(String winnerStatus) {
		return "CLAIMED".equals(winnerStatus) ? "CLAIMED" : "UNCLAIMED";
	}

	public record Board(List<BoardGiveaway> giveaways) {
	}

	public record BoardGiveaway(long giveawayId, String prizeName, String type, String status,
		List<BoardWinner> winners) {
	}

	/**
	 * @param deliveryStatus {@code DELIVERED}(지급 완료). 지급 대기 {@code PENDING}은 추후 구현
	 * @param claimStatus {@code CLAIMED}(수령 확인) 또는 {@code UNCLAIMED}(수령 미확인)
	 */
	public record BoardWinner(String maskedNickname, String deliveryStatus, String claimStatus) {
	}
}
