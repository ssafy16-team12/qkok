package com.team12.platform.ops;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.mock.env.MockEnvironment;

import com.team12.platform.giveaway.service.GiveawayRecoveryService;

class RedisRecoveryRunnerTest {
	private final ChatRecoveryService chats = mock(ChatRecoveryService.class);
	private final GiveawayRecoveryService giveaways = mock(GiveawayRecoveryService.class);

	@Test
	void runsEachRunbookStepWithItsArguments() {
		when(chats.pauseRoom(42)).thenReturn(new ChatRecoveryService.Change("pause-room", "accepting", "paused"));

		run("--command=pause-room", "--room-id=42");
		run("--command=stop-persister", "--room-id=42");
		run("--command=stop-persister", "--room-id=42", "--persister-grace=2s");
		run("--command=restore-seq", "--room-id=42");
		run("--command=restore-seq", "--room-id=42", "--seq-margin=50");
		run("--command=create-replacement-giveaway", "--giveaway-id=7");
		run("--command=reopen-random-giveaway", "--giveaway-id=8");

		verify(chats).pauseRoom(42);
		verify(chats).stopPersister(42, RedisRecoveryRunner.DEFAULT_PERSISTER_GRACE);
		verify(chats).stopPersister(42, Duration.ofSeconds(2));
		verify(chats).restoreSeq(42, RedisRecoveryRunner.DEFAULT_SEQ_MARGIN);
		verify(chats).restoreSeq(42, 50);
		verify(giveaways).replaceFirstCome(7);
		verify(giveaways).reopenRandom(8);
	}

	@Test
	void rejectsMissingOrInvalidArgumentsAndUnknownCommands() {
		assertThatThrownBy(() -> run("--room-id=42")).hasMessageContaining("--command");
		assertThatThrownBy(() -> run("--command=pause-room")).hasMessageContaining("--room-id");
		assertThatThrownBy(() -> run("--command=pause-room", "--room-id=0")).hasMessageContaining("1 이상");
		assertThatThrownBy(() -> run("--command=pause-room", "--room-id=abc")).hasMessageContaining("정수");
		assertThatThrownBy(() -> run("--command=drop-all", "--room-id=42")).hasMessageContaining("알 수 없는");
		verifyNoInteractions(chats, giveaways);
	}

	@Test
	void requiresTheDedicatedProfileWithoutAWebServer() {
		var shared = new MockEnvironment().withProperty("spring.main.web-application-type", "none");
		shared.setActiveProfiles("redis-recovery", "persister");
		var web = new MockEnvironment();
		web.setActiveProfiles("redis-recovery");

		assertThatThrownBy(() -> new RedisRecoveryRunner(shared, chats, giveaways).run(
			new DefaultApplicationArguments("--command=pause-room", "--room-id=42")))
			.hasMessageContaining("단독 프로필");
		assertThatThrownBy(() -> new RedisRecoveryRunner(web, chats, giveaways).run(
			new DefaultApplicationArguments("--command=pause-room", "--room-id=42")))
			.hasMessageContaining("웹 서버");
		verifyNoInteractions(chats, giveaways);
	}

	private void run(String... args) {
		var environment = new MockEnvironment().withProperty("spring.main.web-application-type", "none");
		environment.setActiveProfiles("redis-recovery");
		new RedisRecoveryRunner(environment, chats, giveaways).run(new DefaultApplicationArguments(args));
	}
}
