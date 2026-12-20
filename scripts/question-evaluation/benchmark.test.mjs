import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { current, evaluate, rankCases, replay, selectPolicy, timings } from './benchmark.mjs';

const topics = JSON.parse(readFileSync(new URL('./topics.json', import.meta.url), 'utf8'));

test('조정과 검증의 주제와 문장이 겹치지 않는다', () => {
  assert.equal(new Set(topics.map(t => t.topic)).size, 30);
  assert.equal(new Set(topics.flatMap(t => t.chats)).size, 240);
  for (const split of ['tune', 'holdout']) {
    assert.equal(topics.filter(t => t.split === split && t.chats.length === 8).length, 15);
    const matrix = Array.from({ length: 180 }, (_, i) =>
      Array.from({ length: 180 }, (_, j) => Math.floor(i / 3) === Math.floor(j / 3) ? 1 : 0));
    const cases = rankCases(topics, matrix, split);
    assert.equal(cases.length, 120);
    assert.ok(cases.every(c => topics[Math.floor(c.anchor / 6)].split === split));
    const score = evaluate(cases, selectPolicy(cases));
    assert.equal(score.correct, 60);
    assert.equal(score.wrong, 0);
    assert.equal(score.recall, 1);
  }
});

test('동점과 대표 유사도 미달을 거르고 편입 0건을 통과로 세지 않는다', () => {
  const item = { expected: 0, anchor: 0, best: 0.9, representative: 0.69, gap: 0.1 };
  assert.equal(evaluate([item], current).precision, null);
  assert.equal(evaluate([{ ...item, representative: 0.7, gap: 0.02 }], current).correct, 0);
  assert.equal(evaluate([{ ...item, representative: 0.7, gap: 0.03 }], current).correct, 1);
  assert.equal(selectPolicy([{ ...item, expected: null }]), null);
});

test('재현 시험은 4슬롯 대기와 두 단계 처리 시간을 포함한다', () => {
  const times = ['LLM', 'embedding'].map(id => ({ id, size: 5, start: 0, ms: 1000, retries: 0 }));
  assert.equal(timings(times).p95Ms, 1000);
  // 마지막 두 슬롯 쌍의 처리 완료는 5240·5540ms, 95번째 채팅은 5240 - 2460ms다.
  assert.equal(replay(times, 'embedding', false), 2780);
  assert.ok(replay(times, 'embedding', true) > 5000);
});
