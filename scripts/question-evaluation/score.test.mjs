import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { scoreEvaluation } from './score.mjs';

const fixture = (file) => JSON.parse(readFileSync(new URL(file, import.meta.url), 'utf8'));
const inputs = () => [fixture('./dataset.json'), fixture('./example-predictions.json')];

test('합성 예측의 질문 판별과 편입 점수를 계산한다', () => {
  const { questions, placements } = scoreEvaluation(...inputs());
  assert.deepEqual(questions, {
    truePositives: 16,
    falsePositives: 1,
    falseNegatives: 1,
    trueNegatives: 12,
    recall: 16 / 17,
    precision: 16 / 17,
    latencyMs: { count: 0, p95: null },
  });
  assert.deepEqual(placements, {
    expectedAttachments: 6,
    predictedAttachments: 5,
    correctAttachments: 4,
    correctNewGroups: 6,
    precision: 4 / 5,
    recall: 4 / 6,
    latencyMs: { count: 0, p95: null },
  });
});

test('예측 순서가 달라도 ID로 결과를 대조한다', () => {
  const [dataset, predictions] = inputs();
  const original = scoreEvaluation(dataset, predictions);
  predictions.questions.reverse();
  predictions.placements.reverse();
  assert.deepEqual(scoreEvaluation(dataset, predictions), original);
});

test('정답인 묶음의 다른 앵커도 허용한다', () => {
  const [dataset, predictions] = inputs();
  predictions.placements.find(({ id }) => id === 'g02').attachTo = 'c02';
  assert.equal(scoreEvaluation(dataset, predictions).placements.correctAttachments, 4);
});

test('답변 완료 묶음에 편입하면 정밀도에 오답으로 반영한다', () => {
  const [dataset, predictions] = inputs();
  predictions.placements.find(({ id }) => id === 'g11').attachTo = 'c01';
  assert.equal(scoreEvaluation(dataset, predictions).placements.precision, 4 / 6);
});

test('모든 입력을 새 묶음으로 처리하면 편입 정밀도는 미측정이다', () => {
  const [dataset, predictions] = inputs();
  for (const placement of predictions.placements) {
    placement.attachTo = null;
  }
  const { placements } = scoreEvaluation(dataset, predictions);
  assert.equal(placements.precision, null);
  assert.equal(placements.recall, 0);
});

test('질문을 하나도 찾지 못하면 판별 정밀도는 미측정이다', () => {
  const [dataset, predictions] = inputs();
  for (const prediction of predictions.questions) {
    prediction.isQuestion = false;
  }
  const { questions } = scoreEvaluation(dataset, predictions);
  assert.equal(questions.precision, null);
  assert.equal(questions.recall, 0);
});

test('기록된 지연만 모아 단계별 p95를 계산한다', () => {
  const [dataset, predictions] = inputs();
  const latencies = [500, ...Array.from({ length: 19 }, (_, index) => 19 - index)];
  latencies.forEach((latencyMs, index) => {
    predictions.questions[index].latencyMs = latencyMs;
  });
  predictions.placements[0].latencyMs = 5;
  predictions.placements[1].latencyMs = 25;
  const { questions, placements } = scoreEvaluation(dataset, predictions);
  assert.deepEqual(questions.latencyMs, { count: 20, p95: 19 });
  assert.deepEqual(placements.latencyMs, { count: 2, p95: 25 });
});

test('누락·중복·알 수 없는 예측 ID를 거절한다', () => {
  let [dataset, predictions] = inputs();
  predictions.questions.pop();
  assert.throws(() => scoreEvaluation(dataset, predictions), /누락된 ID c30/u);

  [dataset, predictions] = inputs();
  predictions.placements.push(predictions.placements[0]);
  assert.throws(() => scoreEvaluation(dataset, predictions), /중복 ID g01/u);

  [dataset, predictions] = inputs();
  predictions.placements[0].id = 'unknown';
  assert.throws(() => scoreEvaluation(dataset, predictions), /알 수 없는 ID unknown/u);
});

test('묶음 후보에 없는 앵커를 거절한다', () => {
  const [dataset, predictions] = inputs();
  predictions.placements[0].attachTo = 'c10';
  assert.throws(() => scoreEvaluation(dataset, predictions), /attachTo/u);
});

test('완료 묶음은 편입 정답이 될 수 없다', () => {
  const [dataset, predictions] = inputs();
  dataset.groupCases.find(({ id }) => id === 'g11').validAnchorIds = ['c01'];
  assert.throws(() => scoreEvaluation(dataset, predictions), /편입 정답/u);
});

test('판별 값과 지연 값의 타입을 검증한다', () => {
  let [dataset, predictions] = inputs();
  predictions.questions[0].isQuestion = 'true';
  assert.throws(() => scoreEvaluation(dataset, predictions), /isQuestion/u);

  [dataset, predictions] = inputs();
  predictions.placements[0].latencyMs = -1;
  assert.throws(() => scoreEvaluation(dataset, predictions), /latencyMs/u);
});
