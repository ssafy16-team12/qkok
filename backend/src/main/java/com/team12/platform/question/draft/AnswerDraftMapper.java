package com.team12.platform.question.draft;

import org.apache.ibatis.annotations.Mapper;

/** MySQL AI 답변 초안 Mapper. SQL은 {@code mybatis/answer-draft/AnswerDraftMapper.xml}. */
@Mapper
public interface AnswerDraftMapper {
	int insert(AnswerDraftRow row);
}
