package com.team12.platform.chat.lua;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ChatKeysTest {
	@Test
	@DisplayName("seq 키는 방 번호를 해시 태그로 감싼다")
	void seqKeyWrapsRoomIdInHashTag() {
		assertThat(ChatKeys.seq(42)).isEqualTo("room:{42}:seq");
	}

	@Test
	@DisplayName("chat 키는 방 번호를 해시 태그로 감싼다")
	void chatKeyWrapsRoomIdInHashTag() {
		assertThat(ChatKeys.chat(42)).isEqualTo("room:{42}:chat");
	}

	@Test
	@DisplayName("ended 키는 방 번호를 해시 태그로 감싼다")
	void endedKeyWrapsRoomIdInHashTag() {
		assertThat(ChatKeys.ended(42)).isEqualTo("room:{42}:ended");
		assertThat(ChatKeys.paused(42)).isEqualTo("room:{42}:paused");
	}
}
