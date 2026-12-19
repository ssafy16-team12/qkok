import { readFileSync } from 'node:fs';
import { pathToFileURL } from 'node:url';
import { scoreEvaluation } from './score.mjs';

export const current = [0.8, 0.7, 0.03];
const grid = [];
for (let best = 30; best <= 90; best += 5) {
  for (const spread of [0, 10, 20]) {
    for (const margin of [0.03, 0.08, 0.13]) {
      grid.push([best / 100, (best - spread) / 100, margin]);
    }
  }
}

// 주제마다 앞 세 문장과 다음 세 문장은 각각 같은 답을 요구한다.
// 새 질문마다 해당 묶음이 있는 경우와 없는 경우를 각각 비교한다.
export function rankCases(topics, scores, split) {
  const anchors = topics.flatMap((t, i) => t.split === split ? [6 * i, 6 * i + 3] : []);
  const cases = [];
  for (const target of anchors) {
    for (const offset of [1, 2]) {
      const query = target + offset;
      const ranked = anchors.map(anchor => {
        const representative = scores[query][anchor];
        const best = offset === 1 ? representative : Math.max(representative, scores[query][anchor + 1]);
        if (!Number.isFinite(best) || !Number.isFinite(representative)) throw new Error('유사도 누락');
        return { anchor, best, representative };
      }).sort((a, b) => b.best - a.best || a.anchor - b.anchor);
      for (const present of [true, false]) {
        const [first, second] = ranked.filter(item => present || item.anchor !== target);
        cases.push({ query, expected: present ? target : null, ...first,
          topThree: ranked.slice(0, 3).map(item => item.anchor), gap: second ? first.best - second.best : 2 });
      }
    }
  }
  return cases;
}

export function evaluate(cases, [similarity, representative, margin]) {
  let correct = 0;
  let wrong = 0;
  let expected = 0;
  const errors = [];
  for (const item of cases) {
    if (item.expected !== null) expected++;
    const attach = item.best >= similarity && item.representative >= representative && item.gap >= margin;
    if (!attach) continue;
    if (item.anchor === item.expected) correct++;
    else {
      wrong++;
      errors.push([item.query, item.anchor]);
    }
  }
  return { correct, wrong, expected, missed: expected - correct,
    precision: correct + wrong ? correct / (correct + wrong) : null, recall: expected ? correct / expected : null, errors };
}

export function selectPolicy(cases) {
  const choices = grid.map(policy => ({ policy, ...evaluate(cases, policy) }))
    .filter(item => item.precision >= 0.95 && item.correct > 0)
    .sort((a, b) => b.correct - a.correct || a.wrong - b.wrong || b.policy[0] - a.policy[0]);
  return choices[0]?.policy ?? null;
}

export function timings(times) {
  const sorted = times.map(t => t.ms).sort((a, b) => a - b);
  if (!sorted.length || sorted.some(n => !Number.isFinite(n) || n < 0)) throw new Error('호출 시간 오류');
  const percentile = fraction => Math.round(sorted[Math.ceil(sorted.length * fraction) - 1]);
  return { batches: sorted.length, retries: times.reduce((sum, t) => sum + t.retries, 0),
    meanMs: Math.round(sorted.reduce((sum, n) => sum + n, 0) / sorted.length), p50Ms: percentile(0.5), p95Ms: percentile(0.95) };
}

// 두 방에서 3초 동안 각각 50건을 균일하게 접수한다. 5건씩 차는 즉시 4개 슬롯에 FIFO로 배정한다.
// 분류 지연만 분리해 보는 재현 시험이며 저장·스케줄러·행사 잠금·화면 전파 시간은 제외한다.
export function replay(times, id, withLlm) {
  const durations = name => times.filter(t => t.id === name && t.size === 5)
    .sort((a, b) => a.start - b.start).map(t => t.ms);
  const llm = durations('LLM');
  const embedding = durations(id);
  if (!embedding.length || (withLlm && !llm.length)) throw new Error('5건 묶음 실측 필요');
  const samples = [];
  for (let round = 0; round < 100; round++) {
    const slots = [0, 0, 0, 0];
    const queue = Array.from({ length: 20 }, (_, i) => ({
      ready: Math.floor(i / 2) * 300 + 240, batch: i, classify: withLlm,
    }));
    while (queue.length) {
      queue.sort((a, b) => a.ready - b.ready || a.batch - b.batch);
      const job = queue.shift();
      const slot = slots.indexOf(Math.min(...slots));
      const series = job.classify ? llm : embedding;
      const end = Math.max(job.ready, slots[slot]) + series[(round + job.batch) % series.length];
      slots[slot] = end;
      if (job.classify) queue.push({ ...job, ready: end, classify: false });
      else {
        const first = Math.floor(job.batch / 2) * 300;
        for (let k = 0; k < 5; k++) samples.push(end - first - k * 60);
      }
    }
  }
  return Math.round(samples.sort((a, b) => a - b)[Math.ceil(samples.length * 0.95) - 1]);
}

export function summarize({ mode, topics, predictions, ambiguous, times, runs }) {
  if (topics.length !== 30 || new Set(topics.map(t => t.topic)).size !== topics.length ||
      topics.some(t => t.chats.length !== 8) ||
      ['tune', 'holdout'].some(split => topics.filter(t => t.split === split).length !== 15)) {
    throw new Error('주제 또는 분할 오류');
  }
  const texts = topics.flatMap(t => t.chats);
  if (new Set(texts).size !== texts.length || texts.length !== predictions.length) throw new Error('중복 또는 누락된 채팅');
  const chats = texts.map((text, i) => ({ id: String(i), text, isQuestion: i % 8 < 6 }));
  const questions = predictions.map((isQuestion, i) => ({ id: String(i), isQuestion }));
  const classification = scoreEvaluation({ chats, groupCases: [] }, { questions, placements: [] }).questions;
  const missed = chats.filter((c, i) => c.isQuestion !== predictions[i]).map(c => ({
    ...c, source: ambiguous.includes(Number(c.id)) ? 'LLM' : 'rule',
  }));
  const llm = timings(times.filter(t => t.id === 'LLM'));
  const models = runs.map(({ id, scores }) => {
    if (scores.length !== 180 || scores.some(row => row.length !== 180 || row.some(n => !Number.isFinite(n)))) {
      throw new Error('유사도 행렬 크기 또는 값 오류');
    }
    const tune = rankCases(topics, scores, 'tune');
    const policy = selectPolicy(tune);
    const holdout = rankCases(topics, scores, 'holdout');
    const latency = timings(times.filter(t => t.id === id));
    const positives = holdout.filter(item => item.expected !== null);
    const hitAtOne = positives.filter(item => item.anchor === item.expected).length;
    const hitAtThree = positives.filter(item => item.topThree.includes(item.expected)).length;
    return { id, latency, hitAtOne, hitAtThree,
      burstEmbeddingP95Ms: replay(times, id, false), burstBothP95Ms: replay(times, id, true),
      current: evaluate(holdout, current), policy,
      tune: policy && evaluate(tune, policy), holdout: policy && evaluate(holdout, policy) };
  });
  return { mode, classification, missed, llm, models };
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const file = new URL('../../backend/build/question-evaluation/benchmark.json', import.meta.url);
  console.log(JSON.stringify(summarize(JSON.parse(readFileSync(file, 'utf8'))), null, 2));
}
