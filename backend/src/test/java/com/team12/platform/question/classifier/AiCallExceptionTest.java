package com.team12.platform.question.classifier;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.team12.platform.question.classifier.AiCallException.Reason;

class AiCallExceptionTest {
	@ParameterizedTest
	@CsvSource({
		"400, true, INPUT_ERROR",
		"400, false, REQUEST_REJECTED",
		"401, false, REQUEST_REJECTED",
		"422, true, REQUEST_REJECTED",
		"408, false, TRANSIENT",
		"429, false, TRANSIENT",
		"500, false, TRANSIENT",
		"503, false, TRANSIENT"
	})
	void classifiesHttpFailures(int status, boolean itemInputError, Reason expected) {
		assertThat(Reason.fromHttpStatus(status, itemInputError)).isEqualTo(expected);
	}
}
