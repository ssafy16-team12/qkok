package com.team12.platform.question.classifier;

import static com.team12.platform.question.classifier.GmsTestServer.chatInputs;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import io.micrometer.core.instrument.MeterRegistry;

@ActiveProfiles("classifier")
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
	"qkok.classifier.ai.scheduling-enabled=false", "qkok.classifier.stream.scheduling-enabled=false"
})
class GmsQuestionClassificationIntegrationTest {
	private static final String SCHEMA = "question_gms_" + UUID.randomUUID().toString().replace("-", "");
	private static final GmsTestServer GMS = new GmsTestServer();

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private MeterRegistry metrics;

	@Autowired
	private StoredChatQuestionService storedChat;

	@Autowired
	private GmsQuestionClassificationService classifier;

	private long host;
	private long participant;
	private long otherParticipant;
	private long room;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.hikari.connection-init-sql", () -> "SET search_path TO " + SCHEMA + ", public");
		registry.add("qkok.ai.gms.enabled", () -> true);
		registry.add("qkok.ai.gms.api-key", () -> "gms-test");
		registry.add("qkok.ai.gms.base-url", GMS::baseUrl);
	}

	@BeforeAll
	static void migrate(
		@Autowired
		JdbcTemplate jdbc,
		@Autowired
		DataSource source) {
		jdbc.execute("CREATE SCHEMA " + SCHEMA);
		jdbc.execute("CREATE EXTENSION IF NOT EXISTS vector WITH SCHEMA public");
		new ResourceDatabasePopulator(
			new ClassPathResource("db/migration/V2__create_core_schema.sql"),
			new ClassPathResource("db/migration/V3__add_question_classification_claims.sql"),
			new ClassPathResource("db/migration/V4__add_question_group_embeddings.sql"),
			new ClassPathResource("db/migration/V6__add_room_cursor.sql")).execute(source);
	}

	@AfterAll
	static void stop(
		@Autowired
		JdbcTemplate jdbc) {
		GMS.close();
		jdbc.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
	}

	@BeforeEach
	void prepareRoom() {
		GMS.reset();
		host = insertUser();
		participant = insertUser();
		otherParticipant = insertUser();
		room = insertRoom();
	}

	@Test
	void separatesStartAndEndEvenWhenTheEmbeddingIsIdentical() {
		long start = saveAndRegister(1, participant, "행사 시작은 몇 시인가요?");
		long end = saveAndRegister(2, participant, "행사 종료는 몇 시인가요?");
		long again = saveAndRegister(3, otherParticipant, "행사가 언제 끝나나요?");
		classifier.processRoom(room);

		assertThat(questionGroupId(start)).isNotNull().isNotEqualTo(questionGroupId(end));
		assertThat(questionGroupId(again)).isNotNull().isEqualTo(questionGroupId(end));
	}

	@Test
	void groupsStoredQuestionsUsingBothModelsAndPreservesOriginalText() {
		assertThat(storedChat.register(room, 1)).isFalse();
		long first = saveAndRegister(1, participant, "문의 sample@example.com 행사 일정 확인해 주세요");
		long second = saveAndRegister(2, otherParticipant, "행사 일정은 언제인가요?");
		long rejected = saveAndRegister(3, participant, "다들 응원해 주세요!");
		long repeatedAsker = saveAndRegister(4, participant, "행사 일정을 알려주세요");
		long unrelated = saveAndRegister(5, participant, "주차는 가능한가요?");
		long hostChat = saveAndRegister(6, host, "호스트 채팅인가요?");
		long ignored = saveAndRegister(7, participant, "ㅋㅋㅋ");
		long statement = saveAndRegister(8, participant, "응원합니다 오늘도 최고");

		classifier.processRoom(room);

		long group = questionGroupId(first);
		assertThat(questionGroupId(second)).isEqualTo(group);
		assertThat(questionGroupId(repeatedAsker)).isEqualTo(group);
		assertThat(questionGroupId(unrelated)).isNotEqualTo(group);
		assertThat(stage(rejected)).isEqualTo("REJECTED");
		assertThat(stage(first)).isEqualTo("GROUPED");
		assertThat(source(first)).isEqualTo("LLM");
		assertThat(source(second)).isEqualTo("RULE");
		assertThat(stage(hostChat)).isNull();
		assertThat(stage(ignored)).isNull();
		assertThat(stage(statement)).isNull();
		assertThat(jdbc.queryForMap("""
			SELECT asker_count, representative_text FROM question_groups WHERE id = ?
			""", group)).containsEntry("asker_count", 2)
			.containsEntry("representative_text", "문의 sample@example.com 행사 일정 확인해 주세요");

		assertThat(storedChat.register(room, 1)).isTrue();
		classifier.processRoom(room);
		assertThat(
			jdbc.queryForObject("SELECT COUNT(*) FROM questions WHERE chat_message_id = ?", Integer.class, first))
			.isEqualTo(1);
		assertThat(GMS.requests()).hasSize(2);
		var chat = GMS.requests().getFirst();
		var embed = GMS.requests().getLast();
		assertThat(chat.authorization()).isEqualTo("Bearer gms-test");
		assertThat(embed.authorization()).isEqualTo("Bearer gms-test");
		assertThat(chat.body().path("model").stringValue()).isEqualTo("gpt-4o-mini");
		assertThat(chat.body().path("response_format").path("json_schema").path("strict").booleanValue()).isTrue();
		assertThat(chat.body().path("messages").get(0).path("content").stringValue()).contains("정확히 3건");
		assertThat(chatInputs(chat.body()).get(0).path("text").stringValue())
			.contains("[이메일]").doesNotContain("sample@example.com");
		assertThat(chatInputs(chat.body()).toString()).doesNotContain("언제인가요?");
		assertThat(embed.body().path("model").stringValue()).isEqualTo("text-embedding-3-small");
		assertThat(embed.body().path("dimensions").intValue()).isEqualTo(1536);
		assertThat(embed.body().path("input").toString()).contains("[이메일]").doesNotContain("sample@example.com", "응원");
	}

	@Test
	void appliesAtMostFivePerStageAndDefersRemainingQuestions() {
		for (int sequence = 1; sequence <= 6; sequence++) {
			saveAndRegister(sequence, participant, "행사 일정 확인해 주세요 " + sequence);
		}

		classifier.processRoom(room);

		assertThat(chatInputs(GMS.requests().getFirst().body())).hasSize(5);
		assertThat(GMS.requests().getLast().body().path("input")).hasSize(5);
		assertThat(jdbc.queryForObject("""
			SELECT COUNT(*) FROM questions WHERE chat_room_id = ? AND stage = 'CANDIDATE'
			""", Integer.class, room)).isEqualTo(1);
		classifier.processRoom(room);
		assertThat(jdbc.queryForObject("""
			SELECT COUNT(*) FROM questions WHERE chat_room_id = ? AND stage = 'GROUPED'
			""", Integer.class, room)).isEqualTo(6);
	}

	@Test
	void keepsCandidatesWhenProviderReturnsDuplicateIds() {
		long first = saveAndRegister(1, participant, "행사 일정 확인해 주세요");
		long second = saveAndRegister(2, participant, "주차 확인해 주세요");
		GMS.returnInvalidClassification();

		classifier.processRoom(room);

		assertThat(stage(first)).isEqualTo("CANDIDATE");
		assertThat(stage(second)).isEqualTo("CANDIDATE");
		assertThat(lastError(first)).isEqualTo("RESPONSE_FORMAT");
		assertThat(lastError(second)).isEqualTo("RESPONSE_FORMAT");
		assertThat(GMS.requests()).hasSize(1);
	}

	@Test
	void recordsRateLimitAndLeavesRetrySchedulingToClassificationWorker() {
		long message = saveAndRegister(1, participant, "행사 일정 확인해 주세요");
		GMS.setChatStatus(429);

		classifier.processRoom(room);

		assertThat(stage(message)).isEqualTo("CANDIDATE");
		assertThat(lastError(message)).isEqualTo("TRANSIENT");
		assertThat(GMS.requests()).hasSize(1);
	}

	@Test
	void keepsPendingQuestionWhenProviderReturnsWrongDimensions() {
		long message = saveAndRegister(1, participant, "행사 일정은 언제인가요?");
		GMS.returnInvalidEmbedding();

		classifier.processRoom(room);

		assertThat(stage(message)).isEqualTo("PENDING_EMBED");
		assertThat(lastError(message)).isEqualTo("RESPONSE_FORMAT");
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM question_groups WHERE chat_room_id = ?",
			Integer.class, room)).isZero();
	}

	@Test
	void excludesAnsweredGroupsAndGroupsInOtherRooms() {
		long first = saveAndRegister(1, participant, "행사 일정은 언제인가요?");
		classifier.processRoom(room);
		long answeredGroup = questionGroupId(first);
		jdbc.update("UPDATE question_groups SET status = 'ANSWERED' WHERE id = ?", answeredGroup);

		long second = saveAndRegister(2, participant, "행사 일정은 언제인가요?");
		classifier.processRoom(room);
		assertThat(questionGroupId(second)).isNotEqualTo(answeredGroup);

		room = insertRoom();
		long third = saveAndRegister(1, participant, "행사 일정은 언제인가요?");
		classifier.processRoom(room);
		assertThat(questionGroupId(third)).isNotIn(answeredGroup, questionGroupId(second));
	}

	private void useLarge() {
		jdbc.update("UPDATE chat_rooms SET embedding_profile=? WHERE id=?", GmsEmbeddingProfile.LARGE.getProfileId(),
			room);
		GMS.respondToReview(body -> "{\"q1\":1}");
	}

	@Test
	void groupsOnlyMatchingSessionTimesEvenWithIdenticalEmbeddings() {
		useLarge();
		String original = "2부는 몇 시에 시작해요?";
		long first = saveAndRegister(1, participant, original);
		long same = saveAndRegister(2, participant, "2부 시작 시간이 언제인가요?");
		long relative = saveAndRegister(3, participant, "다음 발표 시작 시간이 언제인가요?");
		long different = saveAndRegister(4, participant, "3부 시작 시간이 언제인가요?");
		long end = saveAndRegister(5, participant, "2부 종료 시간이 언제인가요?");

		classifier.processRoom(room);

		long group = questionGroupId(first);
		assertThat(questionGroupId(same)).isEqualTo(group);
		assertThat(List.of(group, questionGroupId(relative), questionGroupId(different), questionGroupId(end)))
			.doesNotHaveDuplicates();
		assertThat(jdbc.queryForMap("SELECT representative_text, asker_count FROM question_groups WHERE id = ?", group))
			.containsEntry("representative_text", original)
			.containsEntry("asker_count", 1);
		assertThat(GMS.requests()).hasSize(1);
	}

	@Test
	void basesParallelReviewsOnlyOnConfirmedRepresentatives() {
		String dated = "오늘 발표 자료는 어디서 받을 수 있나요?";
		String plain = "발표 자료는 어디서 받을 수 있나요?";
		String slides = "발표 슬라이드는 어디서 받을 수 있나요?";
		for (var texts : List.of(List.of(dated, plain, slides), List.of(dated, plain, plain),
			List.of(plain, slides, dated), List.of(dated, plain, plain, slides, slides))) {
			GMS.reset();
			room = insertRoom();
			useLarge();
			GMS.respondToReview(body -> {
				var inputs = chatInputs(body);
				return IntStream.rangeClosed(1, inputs.size())
					.mapToObj(i -> "\"q" + i + "\":1").collect(Collectors.joining(",", "{", "}"));
			});
			for (int i = 0; i < texts.size(); i++) {
				saveAndRegister(i + 1, i == 0 ? participant : otherParticipant, texts.get(i));
			}
			classifier.processRoom(room);
			assertThat(jdbc.queryForList("SELECT asker_count FROM question_groups WHERE chat_room_id=?",
				Integer.class, room)).containsExactly(2);
			assertThat(jdbc.queryForObject("""
				SELECT count(*) FROM questions WHERE chat_room_id=? AND stage='GROUPED' AND claim_token IS NULL
				""", Integer.class, room)).isEqualTo(texts.size());
			assertThat(GMS.requests()).hasSize(2);
			var reviews = chatInputs(GMS.requests().getLast().body());
			assertThat(reviews).hasSize(texts.getFirst().equals(dated) ? texts.size() - 1 : 1);
			assertThat(reviews).allSatisfy(item -> assertThat(item.path("후보").path("1").stringValue())
				.isEqualTo(texts.getFirst()));
		}
	}

	@Test
	void comparesIndependentNewTopicsWithinOneReviewBatch() {
		useLarge();
		long first = saveAndRegister(1, participant, "오늘 발표 자료는 어디서 받을 수 있나요?");
		long second = saveAndRegister(2, otherParticipant, "발표 자료는 어디서 받을 수 있나요?");
		long third = saveAndRegister(3, participant, "내일 발표 자료는 어디서 받을 수 있나요?");
		long fourth = saveAndRegister(4, otherParticipant, "내일 발표 자료를 어떻게 받을 수 있나요?");
		GMS.respondToReview(body -> "{\"q1\":1,\"q2\":1}");
		classifier.processRoom(room);

		assertThat(questionGroupId(first)).isEqualTo(questionGroupId(second));
		assertThat(questionGroupId(third)).isNotEqualTo(questionGroupId(first));
		assertThat(questionGroupId(fourth)).isEqualTo(questionGroupId(third));
		assertThat(GMS.requests()).hasSize(2);
		assertThat(chatInputs(GMS.requests().getLast().body())).hasSize(2);
	}

	@Test
	void replansUnaskedQuestionWhenAnEarlierMemberAddsADayWithoutEmbeddingAgain() {
		useLarge();
		long first = saveAndRegister(1, participant, "발표 자료는 어디서 받을 수 있나요?");
		long second = saveAndRegister(2, otherParticipant, "오늘 발표 자료는 어디서 받을 수 있나요?");
		long third = saveAndRegister(3, participant, "발표 자료는 어디서 받을 수 있나요?");
		double before = countDecisions("REPLAN", "REVIEW_ONLY");

		classifier.processRoom(room);

		assertThat(questionGroupId(first)).isEqualTo(questionGroupId(second));
		assertThat(stage(third)).isEqualTo("PENDING_EMBED");
		assertThat(countDecisions("REPLAN", "REVIEW_ONLY")).isEqualTo(before + 1);
		assertThat(jdbc.queryForObject("SELECT claim_token FROM questions WHERE chat_message_id=?",
			UUID.class, third)).isNull();
		classifier.processRoom(room);
		assertThat(questionGroupId(third)).isEqualTo(questionGroupId(first));
		assertThat(GMS.requests()).hasSize(3);
		assertThat(GMS.requests().stream().filter(r -> r.body().has("input"))).hasSize(1);
	}

	@Test
	void rechecksNewCandidateEvenWhenPreviousReviewDeclined() {
		useLarge();
		long first = saveAndRegister(1, participant, "오늘 발표 자료는 어디서 받을 수 있나요?");
		long second = saveAndRegister(2, participant, "발표 자료는 어디서 받을 수 있나요?");
		long third = saveAndRegister(3, otherParticipant, "발표 자료를 어떻게 받을 수 있나요?");
		GMS.respondToReview(body -> "{\"q1\":0,\"q2\":0}");
		double before = countDecisions("REVIEW_DECLINED", "REVIEW_ONLY");
		classifier.processRoom(room);
		assertThat(countDecisions("REVIEW_DECLINED", "REVIEW_ONLY")).isEqualTo(before + 1);
		assertThat(questionGroupId(second)).isNotEqualTo(questionGroupId(first));
		assertThat(stage(third)).isEqualTo("PENDING_EMBED");
		GMS.respondToReview(body -> "{\"q1\":2}");
		classifier.processRoom(room);
		assertThat(questionGroupId(third)).isEqualTo(questionGroupId(second));
	}

	private double countDecisions(String reason, String nearest) {
		return metrics.counter("qkok.question.placement", "reason", reason, "nearest", nearest).count();
	}

	@Test
	void reviewsMissingDayInBothOrdersInsteadOfAutomaticallyMergingEvenIdenticalVectors() {
		String dated = "오늘 발표 슬라이드는 어디에서 내려받을 수 있나요?";
		String undated = "방금 보던 발표 자료 다운로드 링크가 궁금해요";
		for (var pair : List.of(List.of(dated, undated), List.of(undated, dated))) {
			GMS.reset();
			room = insertRoom();
			useLarge();
			long first = saveAndRegister(1, participant, pair.getFirst());
			long second = saveAndRegister(2, otherParticipant, pair.getLast());

			classifier.processRoom(room);

			assertThat(questionGroupId(second)).isEqualTo(questionGroupId(first));
			assertThat(GMS.requests().stream().map(request -> request.body().path("messages").toString())
				.filter(messages -> messages.contains(dated) && messages.contains(undated))).hasSize(1);
		}
	}

	@Test
	void refusesAutomaticMatchWhenOnlyANonRepresentativeHasADay() {
		useLarge();
		long neutral = saveAndRegister(1, participant, "발표 자료 다운로드 링크가 있나요?");
		long dated = saveAndRegister(2, otherParticipant, "오늘 발표 자료 다운로드 링크가 있나요?");
		classifier.processRoom(room);
		assertThat(questionGroupId(dated)).isEqualTo(questionGroupId(neutral));

		GMS.reset();
		GMS.respondToReview(body -> "{\"q1\":0}");
		long again = saveAndRegister(3, participant, "발표 자료는 어디서 다운로드 받나요?");
		classifier.processRoom(room);

		assertThat(GMS.requests()).hasSize(2);
		assertThat(questionGroupId(again)).isNotEqualTo(questionGroupId(neutral));
	}

	@Test
	void conflictingMemberDayBlocksEvenWhenTheRepresentativeOmitsIt() {
		useLarge();
		long neutral = saveAndRegister(1, participant, "발표 자료 다운로드 링크가 있나요?");
		long dated = saveAndRegister(2, otherParticipant, "오늘 발표 자료 다운로드 링크가 있나요?");
		classifier.processRoom(room);
		assertThat(questionGroupId(dated)).isEqualTo(questionGroupId(neutral));

		GMS.reset();
		GMS.respondToReview(body -> "{\"q1\":1}");
		long tomorrow = saveAndRegister(3, participant, "내일 발표 자료 다운로드 링크가 있나요?");
		classifier.processRoom(room);

		assertThat(GMS.requests()).hasSize(1);
		assertThat(questionGroupId(tomorrow)).isNotEqualTo(questionGroupId(neutral));
	}

	@Test
	void keepsMissingDaySeparateIfTheReviewFails() {
		useLarge();
		long first = saveAndRegister(1, participant, "오늘 발표 자료 다운로드 링크가 있나요?");
		long second = saveAndRegister(2, otherParticipant, "발표 자료 다운로드 링크가 있나요?");
		GMS.setChatStatus(429);
		double before = countDecisions("REVIEW_FAILED", "REVIEW_ONLY");

		classifier.processRoom(room);

		assertThat(countDecisions("REVIEW_FAILED", "REVIEW_ONLY")).isEqualTo(before + 1);
		assertThat(GMS.requests()).hasSize(2);
		assertThat(questionGroupId(first)).isNotEqualTo(questionGroupId(second));
	}

	@Test
	void considersEarlierQuestionsInSameWindowWithoutPublishingTemporaryGroups() {
		useLarge();
		long first = saveAndRegister(1, participant, "자료 배포 일정은 언제인가요?");
		long second = saveAndRegister(2, otherParticipant, "자료 공유 일정은 언제인가요?");
		classifier.processRoom(room);
		assertThat(questionGroupId(first)).isEqualTo(questionGroupId(second));
		assertThat(
			jdbc.queryForObject("SELECT asker_count FROM question_groups WHERE chat_room_id=?", Integer.class, room))
			.isEqualTo(2);
		assertThat(GMS.requests()).hasSize(2);
	}

	@Test
	void refusesStaleSelectionWhenHostCompletesGroupDuringReview() throws Exception {
		useLarge();
		long first = saveAndRegister(1, participant, "자료 배포 일정은 언제인가요?");
		classifier.processRoom(room);
		long group = questionGroupId(first);
		long second = saveAndRegister(2, otherParticipant, "자료 공유 일정은 언제인가요?");
		var started = new CountDownLatch(1);
		var gate = new CountDownLatch(1);
		GMS.pauseChatUntil(body -> {
			started.countDown();
			return gate;
		});
		try (var tasks = Executors.newVirtualThreadPerTaskExecutor()) {
			var job = tasks.submit(() -> classifier.processRoom(room));
			try {
				assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
				tasks.submit(() -> classifier.processRoom(room)).get(3, TimeUnit.SECONDS);
				assertThat(GMS.requests()).hasSize(3);
				jdbc.update("UPDATE question_groups SET status='ANSWERED' WHERE id=?", group);
			} finally {
				gate.countDown();
			}
			job.get(5, TimeUnit.SECONDS);
		}
		assertThat(questionGroupId(second)).isNotEqualTo(group);
	}

	@Test
	void ignoresExpiredReviewAndRecoversStoredEmbeddingWithoutReembedding() {
		useLarge();
		long first = saveAndRegister(1, participant, "자료 배포 일정은 언제인가요?");
		classifier.processRoom(room);
		long second = saveAndRegister(2, otherParticipant, "자료 공유 일정은 언제인가요?");
		GMS.respondToReview(body -> {
			jdbc.update("UPDATE questions SET lease_until=now()-interval '1 second' WHERE chat_message_id=?", second);
			return "{\"q1\":1}";
		});
		classifier.processRoom(room);
		assertThat(stage(second)).isEqualTo("PENDING_EMBED");
		GMS.respondToReview(body -> "{\"q1\":1}");
		classifier.processRoom(room);
		assertThat(questionGroupId(first)).isEqualTo(questionGroupId(second));
		assertThat(GMS.requests().stream().filter(r -> r.body().has("input"))).hasSize(2);
	}

	@Test
	void leavesReplacementLeaseUntouchedIfAnotherWorkerReclaimsTheQuestion() {
		useLarge();
		saveAndRegister(1, participant, "자료 배포 일정은 언제인가요?");
		classifier.processRoom(room);
		long second = saveAndRegister(2, otherParticipant, "자료 공유 일정은 언제인가요?");
		var replacement = UUID.randomUUID();
		GMS.respondToReview(body -> {
			jdbc.update("UPDATE questions SET claim_token=? WHERE chat_message_id=?", replacement, second);
			return "{\"q1\":1}";
		});
		classifier.processRoom(room);
		assertThat(stage(second)).isEqualTo("PENDING_EMBED");
		assertThat(jdbc.queryForObject("SELECT claim_token FROM questions WHERE chat_message_id=?",
			UUID.class, second)).isEqualTo(replacement);
	}

	@Test
	void detectsBroadcastTopicBeforeReviewAndKeepsDownloadsSeparate() {
		useLarge();
		long watch = saveAndRegister(1, participant, "온라인으로 지금 어디서 볼 수 있나요?");
		long download = saveAndRegister(2, otherParticipant, "발표 자료 내려받는 곳이 어디인가요?");
		classifier.processRoom(room);
		assertThat(questionGroupId(watch)).isNotEqualTo(questionGroupId(download));
		assertThat(GMS.requests()).hasSize(1);
		assertThat(QuestionRejection.of("온라인으로 지금 신청 가능한가요?").topics()).isEmpty();
	}

	@Test
	void checksEveryMemberForConflictsEvenIfTheRepresentativeIsNeutral() {
		useLarge();
		long representative = saveAndRegister(1, participant, "노트북 위치는 어디인가요?");
		long rental = saveAndRegister(2, participant, "노트북 대여 위치는 어디인가요?");
		long returned = saveAndRegister(3, otherParticipant, "노트북 반납 위치는 어디인가요?");
		classifier.processRoom(room);
		assertThat(questionGroupId(rental)).isEqualTo(questionGroupId(representative));
		assertThat(questionGroupId(returned)).isNotEqualTo(questionGroupId(representative));
		assertThat(GMS.requests()).hasSize(1);
	}

	@Test
	void keepsUncertainQuestionsSeparateOnRateLimitAndBlocksOppositeDirections() {
		useLarge();
		long first = saveAndRegister(1, participant, "자료 배포 일정은 언제인가요?");
		long second = saveAndRegister(2, otherParticipant, "자료 공유 일정은 언제인가요?");
		GMS.setChatStatus(429);
		classifier.processRoom(room);
		assertThat(questionGroupId(first)).isNotEqualTo(questionGroupId(second));
		assertThat(GMS.requests()).hasSize(2);
		GMS.reset();
		room = insertRoom();
		useLarge();
		long rental = saveAndRegister(1, participant, "노트북 대여 위치는 어디인가요?");
		long returned = saveAndRegister(2, otherParticipant, "노트북 반납 위치는 어디인가요?");
		classifier.processRoom(room);
		assertThat(questionGroupId(rental)).isNotEqualTo(questionGroupId(returned));
		assertThat(GMS.requests()).hasSize(1);
	}

	private long insertUser() {
		return jdbc.queryForObject("""
			INSERT INTO users (provider, provider_subject, nickname) VALUES ('google', ?, '참여자') RETURNING id
			""", Long.class, UUID.randomUUID().toString());
	}

	private long insertRoom() {
		return jdbc.queryForObject("""
			INSERT INTO chat_rooms (host_id, title, join_code, status)
			VALUES (?, '테스트 행사', LEFT(?, 20), 'LIVE') RETURNING id
			""", Long.class, host, UUID.randomUUID().toString());
	}

	private long saveAndRegister(int sequence, long user, String text) {
		long message = jdbc.queryForObject("""
			INSERT INTO chat_messages (chat_room_id, chat_seq, user_id, content, client_msg_id, received_at)
			VALUES (?, ?, ?, ?, ?, clock_timestamp()) RETURNING id
			""", Long.class, room, sequence, user, text, "message-" + sequence);
		assertThat(storedChat.register(room, sequence)).isTrue();
		return message;
	}

	private String stage(long message) {
		return jdbc.query("SELECT stage FROM questions WHERE chat_message_id = ?",
			(row, index) -> row.getString(1), message).stream().findFirst().orElse(null);
	}

	private String source(long message) {
		return jdbc.queryForObject("SELECT source FROM questions WHERE chat_message_id = ?", String.class, message);
	}

	private String lastError(long message) {
		return jdbc.queryForObject("SELECT last_error_code FROM questions WHERE chat_message_id = ?", String.class,
			message);
	}

	private long questionGroupId(long message) {
		return jdbc.queryForObject("SELECT group_id FROM questions WHERE chat_message_id = ?", Long.class, message);
	}

}
