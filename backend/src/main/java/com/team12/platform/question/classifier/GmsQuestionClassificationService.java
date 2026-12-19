package com.team12.platform.question.classifier;

import java.util.List;
import java.util.Optional;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import com.team12.platform.question.classifier.AiCallException.Reason;
import com.team12.platform.question.classifier.AiRetryPolicy.Stage;
import com.team12.platform.question.classifier.QuestionClassificationBatchService.Work;
import com.team12.platform.question.classifier.QuestionClassificationRepository.ClaimedQuestion;
import com.team12.platform.question.classifier.QuestionClassificationRepository.SuccessStage;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@Service
@Profile("classifier & !local")
@ConditionalOnProperty(name = "qkok.ai.gms.enabled", havingValue = "true")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class GmsQuestionClassificationService {
	private final JdbcClient jdbc;
	private final QuestionClassificationBatchService batches;
	private final GmsQuestionModels models;
	private final QuestionGroupPlacementRepository groups;

	/**
	 * 방에 대기 중인 각 단계에서 한 묶음씩 처리합니다.
	 */
	public void processRoom(long roomId) {
		reserve(roomId, Stage.LLM).ifPresent(this::process);
		reserve(roomId, Stage.EMBEDDING).ifPresent(this::process);
		groups.placeReady(roomId);
	}

	Optional<Work> reserve(long roomId, Stage stage) {
		return batches.reserve(roomId, stage, GmsQuestionModels.MAX_BATCH_SIZE);
	}

	void process(Work work) {
		long roomId = work.batch().roomId();
		switch (work.batch().stage()) {
			case LLM -> batches.process(work,
				(questions, timeout) -> models.classify(readTexts(roomId, questions), timeout),
				(question, accepted) -> {
					jdbc.sql("UPDATE questions SET source = 'LLM' WHERE id = :id")
						.param("id", question.id()).update();
					return accepted ? SuccessStage.PENDING_EMBED : SuccessStage.REJECTED;
				});
			case EMBEDDING -> batches.process(work,
				(questions, timeout) -> models.embed(readTexts(roomId, questions), timeout),
				(question, vector) -> {
					groups.saveEmbedding(question.id(), question.contentVersion(), vector);
					return SuccessStage.PENDING_EMBED;
				});
		}
	}

	private List<String> readTexts(long roomId, List<ClaimedQuestion> questions) {
		var texts = jdbc.sql("""
			SELECT q.id, m.content
			FROM questions q JOIN chat_messages m ON m.id = q.chat_message_id AND m.chat_room_id = q.chat_room_id
			JOIN chat_rooms r ON r.id = q.chat_room_id
			WHERE q.id IN (:ids) AND q.chat_room_id = :roomId AND r.embedding_profile = :profile
			""")
			.param("ids", questions.stream().map(ClaimedQuestion::id).toList())
			.param("roomId", roomId).param("profile", GmsQuestionModels.EMBEDDING_PROFILE)
			.query((row, index) -> new QuestionText(row.getLong("id"), row.getString("content"))).list();
		if (texts.size() != questions.size()) {
			throw new AiCallException(Reason.REQUEST_REJECTED);
		}
		return questions.stream().map(question -> texts.stream()
			.filter(text -> text.id() == question.id()).findFirst().orElseThrow().text()).toList();
	}

	private record QuestionText(long id, String text) {
	}
}
