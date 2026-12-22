# 경품 응모가 질문 목록 상단을 차지한 이유 (QA-180)

[이슈 #180](https://github.com/ssafy16-team12/qkok/issues/180) · [판별 단계](../requirements/SPEC.md#97-질문-추출묶기) · [질문끼리 묶는 단계](question-clustering.md)

## 어떤 문제가 있었나

12월 22일 팀 리허설 7회 집계에서 채팅 28,521건 중 17,765건(62.3%)이 LLM 판별을 거쳤다. 묶음에 들어간 1,089건 중 아래 7개 비질문이 992건(91.1%)을 차지했다. 같은 사람이 보낸 채팅도 포함될 수 있다. 표의 건수와 화면에 보이는 고유 질문자 수는 다르다.

| 문장 | 전체 채팅 | 묶음에 들어간 채팅 |
| --- | ---: | ---: |
| 받고 싶어요 | 422 | 402 |
| 케이크 응모! | 483 | 160 |
| 응모합니다 | 522 | 160 |
| 저도 응모요 | 495 | 66 |
| 저요 저요 | 433 | 52 |
| 오늘 발표 기대돼요 | 1,429 | 96 |
| 소리 잘 들려요 | 1,423 | 56 |

짧은 문의나 물음표 없는 요청을 놓치지 않기 위해 기존 규칙은 5자 이상인 일반 문장도 판별 모델로 보냈다. 공백과 느낌표도 길이에 포함되어 “저요!”는 빠졌지만 “저요 저요”는 통과했다. 모델에는 답을 바라는 요청을 포함하라고만 해 당첨 희망과 자료 요청을 구분할 근거가 부족했다. 위 7개 문장의 오판은 모두 LLM 단계에서 나왔다. 같은 말이 반복되면서 묶음 인원이 커졌고 실제 질문이 밀렸다.

## 어디에서 막았나

- [규칙](../../backend/src/main/java/com/team12/platform/question/classifier/QuestionRuleClassifier.java)은 기호뿐인 입력을 제외하고 물음표와 의문형 어미를 먼저 확인한다. “소리 잘 들려요?”는 질문이다. 공백과 끝 장식을 고려해 문장 전체가 명확한 응모나 반응일 때만 후보 등록을 생략한다. “받고 싶어요”와 달리 “발표 자료 받고 싶어요”에는 구체적인 대상이 있다.
- [판별 프롬프트](../../backend/src/main/java/com/team12/platform/question/classifier/GmsQuestionModels.java)는 답변·자료·진행 조치가 필요한지 먼저 판별한다. 응모와 문의가 섞여도 문의를 살린다. 경품이 열렸다는 이유로 잡담과 질문을 모두 버리면 “응모 방법 알려주세요”까지 놓친다.
- 실시간 소비와 구간 복구는 같은 규칙을 쓴다. 제외한 채팅도 원본 저장과 경품 판정에는 남는다. 기존 질문 행은 소급 삭제하지 않는다. 실제 질문끼리 서로 다른 묶음에 들어가는 문제는 [동시 입력과 재계획 시험](question-clustering.md#같은-질문이-한꺼번에-들어올-때)에서 별도로 측정했다.

## 실제 GMS 판별 시험

기준 커밋 `90a09c8`과 변경 후 각각 [80건](../../scripts/question-evaluation/qa-180-intent.json)을 같은 순서로 3회 실행했다. 보고된 비질문 25건, 추가 반응 10건, 문의·요청 15건, 기존 OPS-05 표본 30건을 사용했다. 240가지 서로 다른 문장으로 해석할 수 없다. 실제 리허설 DB의 반복 빈도나 도착 순서는 재현하지 않았다.

| 지표 | 변경 전 | 변경 후 |
| --- | ---: | ---: |
| 보고된 비질문을 질문으로 판정한 수 (매회) | 4/25 | 0/25 |
| 전체 비질문 중 오판 (매회) | 7/48 | 2/48 |
| 실제 질문 중 누락 (매회) | 1/32 | 0/32 |
| 정밀도 / 재현율 | 81.6% / 96.9% | 94.1% / 100% |
| LLM 판별 대상 / 요청 수 (매회) | 50건 / 10회 | 28건 / 6회 |
| 판별 API 호출 p50 / p95 (3회 합산) | 1.638초 / 3.295초 | 1.746초 / 5.956초 |

각 버전에서 세 번의 판정 결과가 같았다. 변경 전에도 “받고 싶어요” 단일 표본은 오판되지 않았다. 변경 후에는 보고된 25문장 모두 모델 호출 전에 빠진다. 여전히 “친구야, 어디쯤 왔어?”는 물음표 규칙으로, “오늘 시작은 저녁 여섯 시라고 들었어요”는 모델 판별로 잘못 포함됐다. 새 표현 전체에 대해 오판이 사라진다고 볼 수 없다.

**지연 해석** · GPT-4o mini에 최대 5건씩 순차 전송했다. 각 실행의 첫 요청을 포함해 30회와 18회의 소요 시간을 정렬하고 올림한 95% 위치를 사용했다. 변경 후 18회 중 최댓값이 p95여서 속도 개선을 주장할 수 없다. 과거 17,765건은 매번 5건씩 채워도 최소 3,553회 요청이 필요하다. 실제 워커는 빈자리를 채우려고 기다리지 않으며 재시도도 가능하다. 동시 접속 수만으로 요청 수를 정할 수 없다. 대기·임베딩·의미 재판정·DB 반영을 포함하는 평시 5초, 대규모 10초 목표는 별도 부하 시험이 필요하다.

## 재현

Java 21에서 GMS_KEY를 환경에 설정하고 저장소 루트에서 실행한다. 실제 크레딧이 소모된다. `gms` 인자를 빼면 로컬 모의 응답으로 실행 절차만 확인한다. 변경 전에는 동일한 표본 파일을 기준 커밋의 같은 경로에 복사한다.

```sh
(cd backend && ./gradlew evaluateQuestions --args="../scripts/question-evaluation/qa-180-intent.json build/question-evaluation/intent.json gms")
node --input-type=module <<'JS'
import { readFileSync } from 'node:fs'
import { scoreEvaluation } from './scripts/question-evaluation/score.mjs'
const data = JSON.parse(readFileSync('scripts/question-evaluation/qa-180-intent.json'))
const report = JSON.parse(readFileSync('backend/build/question-evaluation/intent.json'))
const result = scoreEvaluation(data, {questions: report.questions, placements: []})
console.log(report.mode, result.questions, report.calls)
JS
```

Redis·PostgreSQL 통합 시험에서는 비질문과 실제 문의를 섞어 저장하고 Stream을 소비한다. 문의 두 건만 다음 단계에 남는지, 처리 대기 건수가 0인지, 같은 구간 복구 시 질문을 다시 만들지 않는지 확인한다.
