package com.team12.platform.question.classifier;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.LongSupplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.team12.platform.question.classifier.AiRetryPolicy.Stage;
import com.team12.platform.question.classifier.QuestionClassificationRepository.ClaimedBatch;
import com.team12.platform.question.classifier.QuestionClassificationRepository.ClaimedQuestion;
import com.team12.platform.question.classifier.QuestionClassificationRepository.SuccessStage;

@Service
@Profile("classifier")
public class QuestionClassificationBatchService {
	private static final Duration BATCH_LIMIT = Duration.ofSeconds(25);
	private static final Duration LLM_CALL_LIMIT = Duration.ofSeconds(20);
	private static final Duration EMBEDDING_CALL_LIMIT = Duration.ofSeconds(10);

	private final QuestionClassificationRepository repository;
	private final AiBatchProcessor batchProcessor = new AiBatchProcessor();
	private final LongSupplier nanoTime;

	@Autowired
	QuestionClassificationBatchService(QuestionClassificationRepository repository) {
		this(repository, System::nanoTime);
	}

	QuestionClassificationBatchService(QuestionClassificationRepository repository, LongSupplier nanoTime) {
		this.repository = repository;
		this.nanoTime = nanoTime;
	}

	@Transactional(propagation = Propagation.NOT_SUPPORTED)
	public <O> int process(long roomId, Stage stage, int maximumBatchSize,
		BiFunction<List<ClaimedQuestion>, Duration, List<O>> call,
		BiFunction<ClaimedQuestion, O, SuccessStage> onSuccess) {
		return reserve(roomId, stage, maximumBatchSize).map(work -> process(work, call, onSuccess)).orElse(0);
	}

	Optional<Work> reserve(long roomId, Stage stage, int maximumBatchSize) {
		long startedAt = nanoTime.getAsLong();
		return repository.claim(roomId, stage, maximumBatchSize).map(batch -> new Work(batch, startedAt));
	}

	record Work(ClaimedBatch batch, long startedAt) {
	}

	@Transactional(propagation = Propagation.NOT_SUPPORTED)
	public <O> int process(Work work, BiFunction<List<ClaimedQuestion>, Duration, List<O>> call,
		BiFunction<ClaimedQuestion, O, SuccessStage> onSuccess) {
		var batch = work.batch();
		var stage = batch.stage();
		Duration callLimit = stage == Stage.LLM ? LLM_CALL_LIMIT : EMBEDDING_CALL_LIMIT;
		var results = batchProcessor.process(batch.questions(),
			() -> BATCH_LIMIT.minusNanos(nanoTime.getAsLong() - work.startedAt()), callLimit, call);
		return repository.complete(batch, results, onSuccess);
	}
}
