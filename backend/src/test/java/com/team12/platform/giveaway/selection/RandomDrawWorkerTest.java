package com.team12.platform.giveaway.selection;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.team12.platform.giveaway.repository.RandomDrawRepository;

class RandomDrawWorkerTest {
	private final RandomDrawRepository draws = mock(RandomDrawRepository.class);
	private final RandomDrawService service = mock(RandomDrawService.class);
	private final RandomDrawWorker worker = new RandomDrawWorker(draws, service, Duration.ofSeconds(30));

	@Test
	void triesEveryClosedGiveawayEvenWhenOneFails() {
		when(draws.findClosedRandomIds(RandomDrawWorker.GIVEAWAYS_PER_RUN)).thenReturn(List.of(1L, 2L, 3L));
		when(service.draw(1L)).thenThrow(new IllegalStateException("DB unavailable"));
		when(service.draw(2L)).thenReturn(RandomDrawService.Outcome.NOT_READY);
		when(service.draw(3L)).thenReturn(RandomDrawService.Outcome.DRAWN);

		worker.drawClosedGiveaways();

		verify(service).draw(1L);
		verify(service).draw(2L);
		verify(service).draw(3L);
	}

	@Test
	void survivesFailureToListGiveaways() {
		when(draws.findClosedRandomIds(RandomDrawWorker.GIVEAWAYS_PER_RUN))
			.thenThrow(new IllegalStateException("DB unavailable"));

		worker.drawClosedGiveaways();
	}
}
