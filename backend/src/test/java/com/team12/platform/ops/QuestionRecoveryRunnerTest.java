package com.team12.platform.ops;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.mock.env.MockEnvironment;

import com.team12.platform.question.classifier.StoredChatQuestionService;
import com.team12.platform.question.classifier.StoredChatQuestionService.RecoveryPage;

class QuestionRecoveryRunnerTest {
	private final StoredChatQuestionService service = mock(StoredChatQuestionService.class);
	private final MockEnvironment environment = new MockEnvironment();
	private final QuestionRecoveryRunner runner = new QuestionRecoveryRunner(environment, service);

	@ParameterizedTest
	@ValueSource(strings = {
		"--room-id=1 --from-seq=2",
		"--room-id=1 --to-seq=2",
		"--from-seq=1 --to-seq=2",
		"--room-id=0 --from-seq=1 --to-seq=2",
		"--room-id=1 --from-seq=-1 --to-seq=2",
		"--room-id=1 --from-seq=3 --to-seq=2",
		"--room-id=1 --from-seq=1 --to-seq=bad",
		"--room-id=1 --from-seq=1 --to-seq=9223372036854775808",
		"--room-id=1 --room-id=2 --from-seq=1 --to-seq=2"
	})
	void rejectsInvalidRangesBeforeQuerying(String options) {
		environment.setActiveProfiles("question-recovery");
		environment.setProperty("spring.main.web-application-type", "none");
		assertThatThrownBy(() -> runner.run(new DefaultApplicationArguments(options.split(" "))))
			.isInstanceOf(IllegalArgumentException.class);
		verifyNoInteractions(service);
	}

	@Test
	void refusesToRunWithWebOrOtherRoles() {
		var args = new DefaultApplicationArguments("--room-id=1", "--from-seq=1", "--to-seq=2");
		environment.setActiveProfiles("question-recovery");
		assertThatThrownBy(() -> runner.run(args)).isInstanceOf(IllegalStateException.class);
		environment.setProperty("spring.main.web-application-type", "none");
		environment.setActiveProfiles("classifier", "question-recovery");
		assertThatThrownBy(() -> runner.run(args)).isInstanceOf(IllegalStateException.class);
		verifyNoInteractions(service);
	}

	@Test
	void advancesPastAnIgnoredPageAndStopsAtTheMaximumSequence() {
		environment.setActiveProfiles("question-recovery");
		environment.setProperty("spring.main.web-application-type", "none");
		when(service.recoverPage(7, 1, Long.MAX_VALUE)).thenReturn(new RecoveryPage(200, 0, 400));
		when(service.recoverPage(7, 401, Long.MAX_VALUE)).thenReturn(new RecoveryPage(200, 1, Long.MAX_VALUE));

		runner.run(new DefaultApplicationArguments("--room-id=7", "--from-seq=1", "--to-seq=" + Long.MAX_VALUE));

		verify(service).recoverPage(7, 1, Long.MAX_VALUE);
		verify(service).recoverPage(7, 401, Long.MAX_VALUE);
		verifyNoMoreInteractions(service);
	}
}
