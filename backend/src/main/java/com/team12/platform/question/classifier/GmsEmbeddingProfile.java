package com.team12.platform.question.classifier;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 차원이 같아도 모델이 다르면 같은 벡터 공간에서 비교할 수 없다. */
@Getter
@RequiredArgsConstructor
enum GmsEmbeddingProfile {
	SMALL("text-embedding-3-small", "oai-te3s-1536-sym-v1"),
	LARGE("text-embedding-3-large", "oai-te3l-1536-sym-v1");

	private final String model;
	private final String profileId;

	static GmsEmbeddingProfile forModel(String name) {
		for (var profile : values()) {
			if (profile.model.equals(name)) {
				return profile;
			}
		}
		throw new IllegalArgumentException("지원하지 않는 임베딩 모델입니다.");
	}
}
