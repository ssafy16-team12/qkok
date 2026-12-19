package com.team12.platform.giveaway.selection;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.stream.LongStream;

import org.junit.jupiter.api.Test;

import com.team12.platform.giveaway.repository.RandomDrawRepository;

class RandomDrawWorkerTest {
	private final RandomDrawRepository draws = mock(RandomDrawRepository.class);
	private final RandomDrawService service = mock(RandomDrawService.class);
	private final RandomDrawWorker worker = new RandomDrawWorker(draws, service, Duration.ofSeconds(30));

	@Test
	void triesEveryClosedGiveawayEvenWhenOneFails() {
		when(draws.findClosedRandomIds(0, RandomDrawWorker.GIVEAWAYS_PER_RUN)).thenReturn(List.of(1L, 2L, 3L));
		when(service.draw(1L)).thenThrow(new IllegalStateException("DB unavailable"));
		when(service.draw(2L)).thenReturn(RandomDrawService.Outcome.NOT_READY);
		when(service.draw(3L)).thenReturn(RandomDrawService.Outcome.DRAWN);

		worker.drawClosedGiveaways();

		verify(service).draw(1L);
		verify(service).draw(2L);
		verify(service).draw(3L);
	}

	@Test
	void continuesPastGiveawaysThatKeepWaitingAndWrapsAround() {
		var firstPage = LongStream.rangeClosed(1, RandomDrawWorker.GIVEAWAYS_PER_RUN).boxed().toList();
		when(draws.findClosedRandomIds(0, RandomDrawWorker.GIVEAWAYS_PER_RUN)).thenReturn(firstPage);
		when(draws.findClosedRandomIds(RandomDrawWorker.GIVEAWAYS_PER_RUN, RandomDrawWorker.GIVEAWAYS_PER_RUN))
			.thenReturn(List.of(77L));
		firstPage.forEach(id -> when(service.draw(id)).thenReturn(RandomDrawService.Outcome.NOT_READY));
		when(service.draw(77L)).thenReturn(RandomDrawService.Outcome.DRAWN);

		worker.drawClosedGiveaways();
		worker.drawClosedGiveaways();
		worker.drawClosedGiveaways();

		// 앞쪽 50개가 계속 대기여도 다음 실행에서 뒤쪽 경품을 추첨하고, 끝에 닿으면 처음부터 다시 본다.
		verify(service).draw(77L);
		verify(draws, org.mockito.Mockito.times(2)).findClosedRandomIds(0, RandomDrawWorker.GIVEAWAYS_PER_RUN);
	}

	@Test
	void survivesFailureToListGiveaways() {
		when(draws.findClosedRandomIds(0, RandomDrawWorker.GIVEAWAYS_PER_RUN))
			.thenThrow(new IllegalStateException("DB unavailable"));

		worker.drawClosedGiveaways();
	}
}
