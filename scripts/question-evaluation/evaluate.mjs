import { readFileSync } from 'node:fs';
import { scoreEvaluation } from './score.mjs';

try {
  const paths = process.argv.slice(2);
  if (paths.length !== 2) {
    throw new Error('사용법: node scripts/question-evaluation/evaluate.mjs <표본 JSON> <예측 JSON>');
  }
  const [dataset, predictions] = paths.map((path) => JSON.parse(readFileSync(path, 'utf8')));
  console.log(JSON.stringify(scoreEvaluation(dataset, predictions), null, 2));
} catch (error) {
  console.error(error.message);
  process.exitCode = 1;
}
