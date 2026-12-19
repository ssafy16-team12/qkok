package com.team12.platform.persist;

import java.sql.SQLException;
import java.util.Set;

import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.transaction.TransactionException;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 묶음 저장 실패의 분류(SPEC 16.2, CHAT-11).
 *
 * <p>일시 오류는 묶음 전체를 롤백한 뒤 같은 위치부터 다시 시도한다. 교착({@code 40P01})·직렬화({@code 40001})·잠금 대기
 * 초과({@code 55P03})·질의 제한 시간은 Spring이 {@link TransientDataAccessException}으로, DB·Redis 연결 끊김은
 * {@link DataAccessResourceFailureException}·{@link RecoverableDataAccessException}으로, 트랜잭션 생성 실패나 제한 시간
 * 초과는 {@link TransactionException}으로 바꿔 준다. 처리기가 명시한 {@link RetryableBatchException}도 재시도한다.
 *
 * <p>Spring의 기본 변환기는 PostgreSQL 잠금 대기 초과({@code 55P03})를 분류하지 못해 {@code UncategorizedSQLException}으로
 * 넘긴다. 그래서 원인 {@link SQLException}의 SQLState도 직접 확인한다.
 *
 * <p>그 밖의 예외(순번 충돌 같은 제약 위반, 저장할 수 없는 레코드, 예상하지 못한 오류)는 다시 해도 같은 결과일 수 있으므로
 * 그 방 처리를 멈추고 경보를 낸다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class BatchFailures {
	/** 직렬화 실패, 교착, 잠금 대기 초과, 문장 제한 시간. */
	private static final Set<String> RETRYABLE_SQL_STATES = Set.of("40001", "40P01", "55P03", "57014");
	/** 연결 오류 계열. */
	private static final String CONNECTION_EXCEPTION_CLASS = "08";

	static boolean isRetryable(Throwable failure) {
		return failure instanceof TransientDataAccessException
			|| failure instanceof RecoverableDataAccessException
			|| failure instanceof DataAccessResourceFailureException
			|| failure instanceof TransactionException
			|| failure instanceof RetryableBatchException
			|| hasRetryableSqlState(failure);
	}

	private static boolean hasRetryableSqlState(Throwable failure) {
		for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
			if (cause instanceof SQLException sql && sql.getSQLState() != null) {
				String state = sql.getSQLState();
				if (RETRYABLE_SQL_STATES.contains(state) || state.startsWith(CONNECTION_EXCEPTION_CLASS)) {
					return true;
				}
			}
			if (cause.getCause() == cause) {
				break;
			}
		}
		return false;
	}
}
