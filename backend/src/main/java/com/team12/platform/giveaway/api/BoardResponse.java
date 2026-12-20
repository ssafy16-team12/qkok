package com.team12.platform.giveaway.api;

import java.util.List;

import com.team12.platform.giveaway.service.BoardService.Board;

/**
 * 행사 현황판. 당첨자는 마스킹한 닉네임과 지급·수령 상태만 담고, 쿠폰 코드·이미지·사용자 ID는 담지 않는다.
 */
public record BoardResponse(List<Giveaway> giveaways) {
	static BoardResponse from(Board board) {
		return new BoardResponse(board.giveaways().stream()
			.map(giveaway -> new Giveaway(giveaway.giveawayId(), giveaway.prizeName(), giveaway.type(),
				giveaway.status(), giveaway.winners().stream()
					.map(winner -> new Winner(winner.maskedNickname(), winner.deliveryStatus(), winner.claimStatus()))
					.toList()))
			.toList());
	}

	public record Giveaway(long giveawayId, String prizeName, String type, String status, List<Winner> winners) {
	}

	public record Winner(String maskedNickname, String deliveryStatus, String claimStatus) {
	}
}
