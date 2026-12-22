package com.team12.platform.question.draft;

import static org.assertj.core.api.Assertions.assertThat;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

/** PostgreSQL에서 맥락을 읽고 MySQL에 MyBatis로 저장하는 실제 경로. 두 DB가 모두 떠 있어야 한다. */
@ActiveProfiles({"api", "local"})
@EnabledIfEnvironmentVariable(named = "TEAM12_RUN_INFRA_TESTS", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {"FLYWAY_ENABLED=true",
	"qkok.answer-draft.enabled=true"})
@Transactional
class AnswerDraftMysqlTest {
	@Autowired
	private JdbcTemplate postgres;

	@Autowired
	@Qualifier(AnswerDraftDatabaseConfiguration.DATA_SOURCE)
	private DataSource mysqlDataSource;

	@Autowired
	private AnswerDraftService drafts;

	@Test
	void readsContextFromPostgresAndSavesDraftToMysql() {
		long host = postgres.queryForObject("""
			INSERT INTO users (provider, provider_subject, nickname) VALUES ('google', 'f1310-host', '호스트') RETURNING id
			""", Long.class);
		long event = postgres.queryForObject("""
			INSERT INTO chat_rooms (host_id, title, join_code, status, started_at)
			VALUES (?, '데모데이', 'F1310LIVE', 'LIVE', now()) RETURNING id
			""", Long.class, host);
		long group = postgres.queryForObject("""
			INSERT INTO question_groups (chat_room_id, representative_text, status, asker_count)
			VALUES (?, '발표 자료는 공유되나요?', 'OPEN', 1) RETURNING id
			""", Long.class, event);
		var mysql = new JdbcTemplate(mysqlDataSource);

		var draft = drafts.draft(group, host, "짧게");

		try {
			assertThat(draft.saved()).isTrue();
			var row = mysql.queryForMap(
				"SELECT event_id, group_id, host_user_id, instruction, draft, model FROM ai_answer_drafts WHERE id = ?",
				draft.draftId());
			assertThat(row).containsEntry("event_id", event).containsEntry("group_id", group)
				.containsEntry("host_user_id", host).containsEntry("instruction", "짧게")
				.containsEntry("draft", draft.draft()).containsEntry("model", "local");
		} finally {
			mysql.update("DELETE FROM ai_answer_drafts WHERE id = ?", draft.draftId());
		}
	}

	@Test
	void defaultJdbcStaysOnPostgresWhileDraftsUseMysql() {
		assertThat(postgres.queryForObject("SELECT version()", String.class)).contains("PostgreSQL");
		assertThat(new JdbcTemplate(mysqlDataSource).queryForObject("SELECT version()", String.class))
			.doesNotContain("PostgreSQL");
	}
}
