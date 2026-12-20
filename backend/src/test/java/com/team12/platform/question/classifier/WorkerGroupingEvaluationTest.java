package com.team12.platform.question.classifier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.LongStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.team12.platform.question.classifier.WorkerGroupingEvaluation.Placed;
import com.team12.platform.question.classifier.WorkerGroupingEvaluation.Result;

class WorkerGroupingEvaluationTest {
	@Test
	void keepsMissedJoinsAndScoresPairsOnlyWithinEachRoom() {
		var placed = List.of(new Placed(1, 1, 10), new Placed(1, 1, 11), new Placed(1, 1, 11),
			new Placed(2, 1, 12));
		assertThat(WorkerGroupingEvaluation.score(placed)).isEqualTo(new Result(1, 0, 2, 1, 1, 2));
	}

	@Test
	void countsEveryWrongPairAndRejectsJoinsIntoAnAlreadyMixedGroup() {
		var placed = List.of(new Placed(1, 1, 10), new Placed(1, 2, 10), new Placed(1, 1, 10));
		assertThat(WorkerGroupingEvaluation.score(placed)).isEqualTo(new Result(1, 2, 0, 0, 2, 1));
	}

	@Test
	void neverReportsPerfectPrecisionForNoPredictions() {
		assertThat(WorkerGroupingEvaluation.score(List.of(new Placed(1, 1, 10))).toString())
			.contains("precision=N/A", "recall=N/A");
	}

	@Test
	void p95UsesNearestRankWithoutChangingSampleOrder() {
		var times = LongStream.rangeClosed(1, 20).boxed().toList().reversed();
		var sample = new WorkerEmbeddings.Sample("simulation", "test", List.of(), List.of(), times);
		assertThat(sample.p95()).isEqualTo(19);
	}

	@Test
	void refusesBrokenTriplesAndIgnoresTheFixedCandidateScores(
		@TempDir
		Path directory) throws IOException {
		var file = directory.resolve("test.tsv");
		var rows = "split\tindex\tquestion\na\t0\t가?\t0,1,1\na\t1\t나\n";
		Files.writeString(file, rows);
		assertThatThrownBy(() -> WorkerEmbeddings.readQuestions(file)).isInstanceOf(IllegalArgumentException.class);
		Files.writeString(file, rows + "a\t2\t다?\n");
		assertThat(WorkerEmbeddings.readQuestions(file)).containsExactly("가?", "나?", "다?");
	}
}
