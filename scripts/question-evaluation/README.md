# 질문 모델 오프라인 평가

OPS-05의 합성 표본과 점수 계산 도구입니다. Node.js 24의 표준 모듈만 사용합니다.

## 실행

저장소 루트에서 실행합니다.

```sh
node scripts/question-evaluation/evaluate.mjs scripts/question-evaluation/dataset.json scripts/question-evaluation/example-predictions.json
node --test scripts/question-evaluation/score.test.mjs
```

예시 예측에는 의도적으로 질문 누락과 잘못된 편입을 넣었습니다. 점수는 질문 재현율 `16/17`, 편입 정밀도 `4/5`, 편입 재현율 `4/6`이며 예시의 지연은 미측정입니다.

## 표본과 예측

- `dataset.json`의 `chats`는 채팅 ID, 본문, `isQuestion` 정답으로 구성합니다. `isQuestion`은 진행자에게 답변이나 안내를 요청하는 경우 `true`입니다. 참가자끼리의 대화와 인사·감탄·링크 단독 입력은 `false`입니다.
- `groupCases`는 이미 묶음이 있는 상황에서 새 질문의 편입을 판단하는 사례입니다. `chatId`는 평가할 질문, `candidateIds`는 후보 묶음을 식별하는 질문, `validAnchorIds`는 허용되는 편입 정답입니다. 빈 정답 목록은 새 묶음이 정답이라는 뜻입니다. `closedCandidateIds`는 답변을 마친 묶음을 나타냅니다.
- 예측 파일의 `questions`에는 채팅 ID와 `isQuestion`, `placements`에는 사례 ID와 `attachTo`를 기록합니다. `attachTo`는 후보 ID 또는 새 묶음을 뜻하는 `null`입니다. 각 예측에 측정한 `latencyMs`를 선택적으로 추가할 수 있습니다. ID는 순서와 관계없이 표본마다 한 번만 나와야 합니다.

## 점수 해석

- **질문 재현율**은 실제 질문 중 찾아낸 비율입니다. 질문 정밀도는 질문으로 분류한 항목 중 실제 질문의 비율입니다.
- **편입 정밀도**는 기존 묶음에 편입하겠다고 한 건 중 맞춘 비율입니다. **편입 재현율**은 편입이 정답인 사례 중 맞춘 비율입니다. 편입 재현율을 함께 보면 모든 질문을 새 묶음으로 보내서 편입을 피하는 경우를 확인할 수 있습니다.
- 비율은 `0`부터 `1` 사이 값입니다. 분모가 0인 지표와 지연을 기록하지 않은 단계의 p95는 `null`입니다. 지연은 기록된 표본 수와 함께 보고하며, p95는 오름차순 기준 `ceil(표본 수 × 0.95)`번째 값입니다.

모델 비교 시에는 후보 모델과 기준값에 같은 표본·전처리를 적용하고, 예측과 지연 기록을 이 도구에 넣습니다. 합성 표본은 계산과 평가 절차의 재현을 위한 예시이며, 실제 모델 성능 목표 달성 여부는 후속 평가에서 확인합니다.
