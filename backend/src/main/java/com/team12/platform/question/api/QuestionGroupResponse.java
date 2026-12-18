package com.team12.platform.question.api;

record QuestionGroupResponse(long groupId, String representativeText, int askerCount, String status,
	long questionCount) {
}
