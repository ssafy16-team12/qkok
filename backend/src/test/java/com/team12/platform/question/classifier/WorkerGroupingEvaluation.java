package com.team12.platform.question.classifier;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.UUID;
import java.util.stream.IntStream;

import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;

import com.team12.platform.question.classifier.WorkerEmbeddings.Sample;

/** 외부 호출이 끝난 뒤 모델별로 독립된 스키마에서 운영 SQL을 실행하고 전체를 롤백한다. */
final class WorkerGroupingEvaluation {
	private final JdbcTemplate jdbc;
	private final QuestionGroupPlacementRepository placement;

	private WorkerGroupingEvaluation(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
		placement = new QuestionGroupPlacementRepository(JdbcClient.create(jdbc));
	}

	public static void main(String[] args) throws IOException {
		var texts = WorkerEmbeddings.readQuestions(Path.of(args[0]));
		String url = System.getenv("DB_URL");
		if (url == null || !url.startsWith("jdbc:postgresql:")) {
			throw new IllegalArgumentException("평가용 PostgreSQL DB_URL을 지정해야 합니다.");
		}
		var db = new DriverManagerDataSource(url,
			System.getenv().getOrDefault("DB_USERNAME", "platform"), System.getenv("DB_PASSWORD"));
		var transaction = new TransactionTemplate(new DataSourceTransactionManager(db));
		for (String name : WorkerEmbeddings.MODELS) {
			var file = Path.of(args[1], name + ".json");
			var sample = WorkerEmbeddings.JSON.readValue(file.toFile(), Sample.class);
			if (!sample.model().equals(name) || !sample.texts().equals(texts)
				|| sample.vectors().size() != texts.size() || !sample.mode().equals(args[2])) {
				throw new IllegalArgumentException("모델, 입력 표본 또는 실행 모드가 다릅니다.");
			}
			transaction.executeWithoutResult(status -> {
				status.setRollbackOnly();
				var jdbc = new JdbcTemplate(db);
				String schema = "qa122_" + UUID.randomUUID().toString().replace("-", "");
				jdbc.execute("CREATE SCHEMA " + schema);
				jdbc.execute("SET LOCAL search_path TO " + schema + ", public");
				new ResourceDatabasePopulator(
					new ClassPathResource("db/migration/V2__create_core_schema.sql"),
					new ClassPathResource("db/migration/V3__add_question_classification_claims.sql"),
					new ClassPathResource("db/migration/V4__add_question_group_embeddings.sql")).execute(db);
				new WorkerGroupingEvaluation(jdbc).evaluate(sample);
			});
		}
	}

	private void evaluate(Sample sample) {
		jdbc.update("""
			INSERT INTO users (provider, provider_subject, nickname)
			SELECT 'google', i::text, '참여자' || i FROM generate_series(1, ?) i
			""", sample.texts().size() + 1);
		System.out.printf("%s %s calls=%d p95Ms=%d%n", sample.mode(), sample.model(),
			sample.milliseconds().size(), sample.p95());
		int count = sample.texts().size();
		if (count == 252) {
			// 기존 부하 시험과 같은 순번을 검산한다. 서로 다른 출처의 동의 질문은 한 행사에 섞지 않는다.
			replay(sample, 0, 100, 2, false);
			scenarios(sample, 0, 180);
			scenarios(sample, 180, 72);
		} else {
			scenarios(sample, 0, count);
		}
	}

	private void scenarios(Sample sample, int from, int count) {
		replay(sample, from, count, 1, false);
		replay(sample, from, count, 2, false);
		replay(sample, from, count, 2, true);
	}

	private void replay(Sample sample, int from, int count, int roomCount, boolean shuffle) {
		var order = new ArrayList<>(IntStream.range(from, from + count).boxed().toList());
		if (shuffle) {
			Collections.shuffle(order, new Random(122));
		}
		var placed = new ArrayList<Placed>();
		for (int number = 0; number < roomCount; number++) {
			long room = jdbc.queryForObject("""
				INSERT INTO chat_rooms(host_id,title,join_code,status)
				VALUES (1,'평가',LEFT(?,20),'LIVE') RETURNING id
				""", Long.class, UUID.randomUUID().toString());
			int sequence = 0;
			for (int index : order) {
				if (index % roomCount != number) {
					continue;
				}
				long id = stage(room, ++sequence, index, sample);
				placement.placeReady(room);
				long group = jdbc.queryForObject("SELECT group_id FROM questions WHERE id=? AND stage='GROUPED'",
					Long.class, id);
				// 정답은 편입 이후에만 참조한다. 연속된 세 문장이 같은 답을 공유한다.
				placed.add(new Placed(room, index / 3, group));
			}
		}
		System.out.printf("n=%d rooms=%d shuffle=%b %s%n", count, roomCount, shuffle, score(placed));
	}

	private long stage(long room, int sequence, int index, Sample sample) {
		long user = index + 2L;
		long message = jdbc.queryForObject("""
			INSERT INTO chat_messages(chat_room_id,chat_seq,user_id,content,client_msg_id,received_at)
			VALUES (?,?,?,?,?,clock_timestamp()) RETURNING id
			""", Long.class, room, sequence, user, sample.texts().get(index), "msg-" + sequence);
		long id = jdbc.queryForObject("""
			INSERT INTO questions(chat_room_id,chat_message_id,user_id,status,stage,source)
			VALUES (?,?,?,'AUTO','PENDING_EMBED','RULE') RETURNING id
			""", Long.class, room, message, user);
		placement.saveEmbedding(id, 0, sample.vectors().get(index));
		return id;
	}

	static Result score(List<Placed> placed) {
		int tp = 0;
		int fp = 0;
		int fn = 0;
		int correctJoins = 0;
		int joins = 0;
		int possible = 0;
		for (int i = 0; i < placed.size(); i++) {
			var current = placed.get(i);
			boolean expected = false;
			boolean joined = false;
			boolean wrong = false;
			for (var other : placed.subList(0, i)) {
				if (current.room() != other.room()) {
					continue;
				}
				boolean same = current.label() == other.label();
				expected |= same;
				if (current.group() == other.group()) {
					joined = true;
					if (same) {
						tp++;
					} else {
						wrong = true;
						fp++;
					}
				} else if (same) {
					fn++;
				}
			}
			possible += expected ? 1 : 0;
			joins += joined ? 1 : 0;
			correctJoins += joined && !wrong ? 1 : 0;
		}
		return new Result(tp, fp, fn, correctJoins, joins, possible);
	}

	record Placed(long room, int label, long group) {
	}

	record Result(int tp, int fp, int fn, int correctJoins, int joins, int possible) {
		private static String rate(int numerator, int denominator) {
			return denominator == 0 ? "N/A" : String.format(Locale.ROOT, "%.1f%%", 100.0 * numerator / denominator);
		}

		@Override
		public String toString() {
			return "pairs=" + tp + "/" + fp + "/" + fn + " precision=" + rate(tp, tp + fp)
				+ " recall=" + rate(tp, tp + fn) + " joins=" + correctJoins + "/" + joins + "/" + possible
				+ " precision=" + rate(correctJoins, joins) + " recall=" + rate(correctJoins, possible);
		}
	}
}
