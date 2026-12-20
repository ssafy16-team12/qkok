package com.team12.platform.persist;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionTimedOutException;

class BatchFailuresTest {
	private static UncategorizedSQLException uncategorized(String sqlState) {
		return new UncategorizedSQLException("persist", "SQL", new SQLException("db error", sqlState));
	}

	@Test
	void retriesTransientDatabaseRedisAndTransactionFailures() {
		List<RuntimeException> transientFailures = List.of(
			new CannotAcquireLockException("lock timeout 55P03"),
			new PessimisticLockingFailureException("deadlock 40P01 / serialization 40001"),
			new QueryTimeoutException("statement timeout"),
			new RecoverableDataAccessException("connection reset"),
			new CannotGetJdbcConnectionException("pool exhausted"),
			new RedisConnectionFailureException("redis offline"),
			new CannotCreateTransactionException("no connection"),
			new TransactionTimedOutException("transaction timeout"),
			new RetryableBatchException("coupon expired while judging"),
			// Spring 기본 변환기가 분류하지 못하는 PostgreSQL 상태는 SQLState로 판단한다.
			uncategorized("55P03"), uncategorized("40P01"), uncategorized("40001"), uncategorized("57014"),
			uncategorized("08006"));

		assertThat(transientFailures).allMatch(BatchFailures::isRetryable);
	}

	@Test
	void haltsOnDataProblemsAndUnexpectedErrors() {
		List<RuntimeException> haltingFailures = List.of(
			new DuplicateKeyException("chat_seq conflict"),
			new DataIntegrityViolationException("unknown user"),
			new InvalidChatRecordException("seq"),
			new BadSqlGrammarException("select", "SELECT", new SQLException("syntax")),
			new IllegalStateException("unexpected"),
			uncategorized("23505"), uncategorized("22021"));

		assertThat(haltingFailures).noneMatch(BatchFailures::isRetryable);
	}
}
