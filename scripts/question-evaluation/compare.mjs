import { readFileSync } from 'node:fs';
import { scoreEvaluation } from './score.mjs';

const read = path => JSON.parse(readFileSync(new URL(path, import.meta.url), 'utf8'));
const dataset = read('./dataset.json');
const report = read('../../backend/build/question-evaluation/results.json');
const timings = ['LLM', 'EMBEDDING'].map(stage => {
  const times = report.calls.filter(call => call.stage === stage).map(call => call.latencyMs).sort((a, b) => a - b);
  return { stage, calls: times.length, p95Ms: times[Math.ceil(times.length * 0.95) - 1] ?? null };
});
const comparisons = report.comparisons.map(({ policy, placements }) => {
  const result = scoreEvaluation(dataset, { questions: report.questions, placements });
  return { policy, ...result };
});
const runtime = scoreEvaluation(dataset, { questions: report.questions, placements: report.runtimePlacements });
const { mode, chatModel, embeddingModel } = report;
console.log(JSON.stringify({ mode, chatModel, embeddingModel, timings, runtime, comparisons }, null, 2));
