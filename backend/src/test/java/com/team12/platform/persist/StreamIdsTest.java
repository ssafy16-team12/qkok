package com.team12.platform.persist;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class StreamIdsTest {
	@ParameterizedTest
	@CsvSource({
		"1700000000001-0, 1700000000000-9, true",
		"1700000000000-10, 1700000000000-9, true",
		"1700000000000-1, 0-0, true",
		"1700000000000-0, 1700000000000-0, false",
		"999-0, 1000-0, false"
	})
	void comparesTimeThenSequenceNumerically(String id, String other, boolean after) {
		assertThat(StreamIds.isAfter(id, other)).isEqualTo(after);
	}
}
