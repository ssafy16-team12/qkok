function indexById(items, label) {
  if (!Array.isArray(items)) {
    throw new TypeError(label + '은 배열이어야 합니다.');
  }

  const indexed = new Map();
  for (const item of items) {
    if (typeof item?.id !== 'string' || item.id.trim() === '') {
      throw new TypeError(label + '에 비어 있지 않은 ID가 필요합니다.');
    }
    if (indexed.has(item.id)) {
      throw new Error(label + '의 중복 ID ' + item.id);
    }
    indexed.set(item.id, item);
  }
  return indexed;
}

function validateIds(ids, allowed, label) {
  if (!Array.isArray(ids) || new Set(ids).size !== ids.length || ids.some((id) => !allowed.has(id))) {
    throw new Error(label + '에 중복되거나 유효하지 않은 ID가 있습니다.');
  }
}

function matchPredictions(items, expected, label) {
  const indexed = indexById(items, label);
  for (const id of indexed.keys()) {
    if (!expected.has(id)) {
      throw new Error(label + '의 알 수 없는 ID ' + id);
    }
  }
  for (const id of expected.keys()) {
    if (!indexed.has(id)) {
      throw new Error(label + '의 누락된 ID ' + id);
    }
  }
  return indexed;
}

function ratio(numerator, denominator) {
  return denominator === 0 ? null : numerator / denominator;
}

function latencySummary(predictions) {
  const timings = [];
  for (const { id, latencyMs } of predictions.values()) {
    if (latencyMs === undefined) {
      continue;
    }
    if (!Number.isFinite(latencyMs) || latencyMs < 0) {
      throw new TypeError(id + '의 latencyMs는 0 이상의 유한한 숫자여야 합니다.');
    }
    timings.push(latencyMs);
  }

  timings.sort((left, right) => left - right);
  const rank = Math.ceil(timings.length * 0.95);
  return { count: timings.length, p95: timings[rank - 1] ?? null };
}

function scoreQuestions(chats, predictions) {
  const counts = { truePositives: 0, falsePositives: 0, falseNegatives: 0, trueNegatives: 0 };
  for (const [id, chat] of chats) {
    const { isQuestion } = predictions.get(id);
    if (typeof chat.isQuestion !== 'boolean' || typeof isQuestion !== 'boolean') {
      throw new TypeError(id + '의 isQuestion은 true 또는 false여야 합니다.');
    }

    if (chat.isQuestion) {
      counts[isQuestion ? 'truePositives' : 'falseNegatives']++;
    } else {
      counts[isQuestion ? 'falsePositives' : 'trueNegatives']++;
    }
  }

  const { truePositives, falseNegatives, falsePositives } = counts;
  return {
    ...counts,
    recall: ratio(truePositives, truePositives + falseNegatives),
    precision: ratio(truePositives, truePositives + falsePositives),
    latencyMs: latencySummary(predictions),
  };
}

function scorePlacements(chats, cases, predictions) {
  let expectedAttachments = 0;
  let predictedAttachments = 0;
  let correctAttachments = 0;
  let correctNewGroups = 0;
  for (const [id, groupCase] of cases) {
    const { chatId, candidateIds, validAnchorIds, closedCandidateIds = [] } = groupCase;
    if (chats.get(chatId)?.isQuestion !== true) {
      throw new Error(id + '의 분류 대상은 표본에 있는 질문이어야 합니다.');
    }
    validateIds(candidateIds, chats, id + '의 후보');
    if (candidateIds.some((candidate) => candidate === chatId || !chats.get(candidate).isQuestion)) {
      throw new Error(id + '의 후보는 분류 대상과 다른 질문이어야 합니다.');
    }

    const candidates = new Set(candidateIds);
    validateIds(closedCandidateIds, candidates, id + '의 완료 묶음');
    const openCandidates = new Set(candidateIds.filter((candidate) => !closedCandidateIds.includes(candidate)));
    validateIds(validAnchorIds, openCandidates, id + '의 편입 정답');

    const canAttach = validAnchorIds.length > 0;
    expectedAttachments += Number(canAttach);
    const { attachTo } = predictions.get(id);
    if (attachTo === null) {
      correctNewGroups += Number(!canAttach);
      continue;
    }
    if (!candidates.has(attachTo)) {
      throw new Error(id + '의 attachTo는 후보 ID 또는 null이어야 합니다.');
    }
    predictedAttachments++;
    correctAttachments += Number(validAnchorIds.includes(attachTo));
  }

  return {
    expectedAttachments,
    predictedAttachments,
    correctAttachments,
    correctNewGroups,
    precision: ratio(correctAttachments, predictedAttachments),
    recall: ratio(correctAttachments, expectedAttachments),
    latencyMs: latencySummary(predictions),
  };
}

export function scoreEvaluation(dataset, predictions) {
  const chats = indexById(dataset?.chats, '채팅 표본');
  const cases = indexById(dataset?.groupCases, '묶음 표본');
  const questions = matchPredictions(predictions?.questions, chats, '질문 예측');
  const placements = matchPredictions(predictions?.placements, cases, '편입 예측');
  return {
    questions: scoreQuestions(chats, questions),
    placements: scorePlacements(chats, cases, placements),
  };
}
