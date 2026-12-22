# 일반 채팅이 호스트 질문으로 올라온 이유

[질문 판별 기준](../requirements/SPEC.md#97-질문-추출묶기) · [별도 단계인 질문 군집화](question-clustering.md)

## QA-200 · 호스트가 답할 질문을 먼저 가려내기

[이슈 #200](https://github.com/ssafy16-team12/qkok/issues/200) · [규칙 판별기](../../backend/src/main/java/com/team12/platform/question/classifier/QuestionRuleClassifier.java) · [모델 지시문](../../backend/src/main/java/com/team12/platform/question/classifier/GmsQuestionModels.java)

### 응모 문장을 걸렀는데도 오판이 남은 이유

이전 리허설에서 반복된 응모와 감상 표현을 제외한 뒤에도, 직접 입력한 무의미한 채팅이 질문 목록에 등장했다. 이때의 전체 채팅이나 운영 로그를 확보하지 않았으므로 실제 행사에서 몇 퍼센트가 잘못 올라왔는지는 알 수 없다. 대신 당시 입력 예시를 포함해 판별 경로를 재현했다.

짧은 질문을 놓치지 않고 외부 호출도 줄이기 위해 기존 규칙은 물음표 또는 의문형 어미를 강한 신호로 취급했다. 이 판단을 응모 검사보다 먼저 했다. 그래서 “저요?”나 “ㅁㄴㅇ치ㅏㅢㅏ므치ㅏ므치마느ㅏ밍ㅁㄴ?”처럼 일부 완성형 글자와 물음표가 섞이면 LLM에 질문 여부를 묻기도 전에 통과했다. “와 신나요”의 끝 두 글자도 의문형으로 읽혔다. 나머지 문장에는 5자 이상이면 모델에 보내는 경로가 있어 긴 감상과 대화도 판별 대상이 됐다.

한 번 통과하면 이후 임베딩과 의미 재판정은 **어느 질문과 묶을지**만 결정한다. 같은 잡담이 반복되면 큰 묶음이 되어 호스트가 답해야 할 질문을 밀어낼 수 있다. 이 때문에 유사도 임계값은 유지하고 후보 등록과 질문 판별을 고쳤다.

### 어디서 결정하는가

| 채팅 예시 | 처리 | 판단 근거 |
| --- | --- | --- |
| 저요? / 와 신나요 / 자모와 글자가 섞인 무작위 입력 예시 | 제외 | 단독 응모·반응이거나 문의 단서가 없다. |
| 여러분 들리세요? | 제외 | 청중을 부르고 행사 대상이나 별도 요청이 없다. |
| 응모합니다! 접수 마감이 몇 시인가요? | 질문 확정 | 응모 뒤에 접수 마감 시각을 묻는다. |
| 랜덤 경품 응모 방법 알려주세요 | 질문 확정 | 대상과 필요한 정보가 모두 드러난다. |
| 소리 잘 들려요? / 음량 올려 주세요 / 왜 큐를 쓰셨나요? | 모델 검토 | 상태 확인, 조치 요청, 발표 내용 문의를 문장별로 구분한다. |

규칙은 물음표와 길이만으로 질문을 확정하지 않는다. 의문사·어미·요청 표현 등이 보이면 생소한 발표 주제도 모델이 검토할 수 있다. 모델은 묶음 안의 다른 문장을 근거로 빈 내용을 채우지 않는다. 답변이나 조치가 필요한지 불분명하면 일반 채팅으로 처리한다. API 오류는 판정 실패로 남겨 기존 재시도 경로를 따른다. 원본 채팅 저장, 경품 응모 판정, 이미 만든 질문에는 영향을 주지 않는다.

### 실제 GMS로 확인한 결과

기준 커밋 `2444326`과 수정안을 같은 순서로 비교했다. [기존 80건](../../scripts/question-evaluation/qa-180-intent.json) 뒤에 [추가 80건](../../scripts/question-evaluation/qa-200-intent.json)을 붙였다. 1회당 질문 64건, 일반 채팅 96건이다. 추가 표본은 직접 작성한 재현용 사례로, 문장 부호를 붙인 반응·사담과 명확한 요청을 의도적으로 많이 포함한다. 세 번 반복한 결과를 합산했다. 같은 입력을 반복하므로 480개의 독립 표본으로 볼 수 없다.

| 항목 | 변경 전 | 1차 수정 | 최종 |
| --- | ---: | ---: | ---: |
| 질문 정밀도 | 63.00% | 99.42% | 100.00% |
| 질문 재현율 | 98.44% | 88.54% | 98.44% |
| 올바르게 찾은 질문 / 오판 / 누락 (3회 합산) | 189 / 111 / 3 | 170 / 1 / 22 | 189 / 0 / 3 |
| 모델로 보낸 채팅 / 요청 수 (1회) | 57건 / 12회 | 59건 / 12회 | 41건 / 9회 |
| 판별 호출 p50 / p95 (3회 합산) | 1.812초 / 3.872초 | 1.840초 / 4.434초 | 1.817초 / 4.745초 |

최종안은 세 번 모두 일반 채팅 96건을 전부 제외하고 질문 64건 중 63건을 찾았다. 누락 수는 같지만 대상이 바뀌었다. 변경 전 놓친 “화장실 어디예요”를 찾아냈고 “소리 잘 들려요?”는 모델에 전달했으나 세 번 모두 일반 채팅으로 판정했다. 음량 조절이 목적이라면 “마이크 소리 좀 키워 주세요”처럼 구체적인 조치를 요청할 때 세 번 모두 통과했다. 요청 수는 25% 줄었지만 p95는 약 0.87초 늘었다.

첫 수정안에서는 확정 조건을 좁히고 지시문에 모호한 입력을 제외하도록 명시했다. 정밀도는 올랐지만 “화장실 어디예요”, “주차비 얼마예요” 같은 구체적인 질문도 놓쳐 재현율 목표 90%에 미달했다. 장소·요금·신청 방법·조건처럼 무엇을 답해야 하는지 분명한 표현을 물음표 없이도 인정했다. 중간 시험에서 “여러분 들리세요?”가 3회 중 2회 질문이 되어, 청중을 부르는 말에 행사 대상과 요청이 모두 없으면 모델에 넘기기 전에 제외했다. 행사 문의나 요청이 섞여 있으면 모델이 다시 살핀다.

### 다른 주제에서도 유지되는가

[OPS-05의 30개 주제](../../scripts/question-evaluation/topics.json)에서 주제별 질문 6건과 일반 채팅 2건을 읽어 240건을 별도로 비교했다. 문장 순서를 유지하고 버전별로 한 번씩 실행했다.

| 지표 | 변경 전 | 최종 |
| --- | ---: | ---: |
| 질문 정밀도 | 96.26% | 100.00% |
| 질문 재현율 | 100.00% | 99.44% |
| 올바르게 찾은 질문 / 오판 / 누락 | 180 / 7 / 0 | 179 / 0 / 1 |
| 모델로 보낸 채팅 / 요청 수 | 114건 / 23회 | 115건 / 23회 |
| 판별 호출 p95 | 2.112초 | 4.142초 |

중간 시험에서 “같이”를 청중을 부르는 말로 처리해 “아이랑 같이 들어가도 될까요?”가 모델에 도달하지 않았다. 동반을 나타내는 이 단어를 청중 검사에서 빼고 촬영·자료 사용 허가 문의도 보완했다. 다시 측정했을 때 아이 동반 문의는 통과했지만 “강아지랑 같이 들어가도 될까요?”는 모델이 일반 채팅으로 보았다. 비슷한 문장도 모델 결과는 달라질 수 있다. 모델로 넘기는 문장이 달라지면 한 요청에 포함되는 이웃 문장도 바뀌므로 개선 폭 전체를 특정 규칙 하나의 효과로 볼 수 없다.

이 마지막 수정은 첫 160건에서 모든 규칙 분기와 모델 입력 순서가 같고 판별 지시문과 호출 설정도 동일함을 확인했다. 첫 표에는 기존 3회 실측을 유지하고, 분기가 달라진 240건은 재측정했다.

정밀도는 질문으로 올린 것 중 정답인 비율이고, 재현율은 실제 질문 중 찾아낸 비율이다. 두 표본 모두 조정 과정에서 확인했으므로 새 행사에서의 품질을 보장하지 않는다. 운영에서는 새 행사에서 호스트에게 노출한 질문과 제외한 채팅을 함께 표본 추출해야 누락까지 측정할 수 있다.

**시간 측정 범위** · Java 21 평가기로 실제 GPT-4o mini에 최대 5건을 묶어 순차 요청했다. 첫 호출을 포함해 각 요청의 모델 호출부터 응답 검증까지 걸린 시간을 정렬하고 올림한 95% 순번을 골랐다. 규칙만으로 처리한 채팅에 0초를 넣지 않았다. 표본별 요청 수가 적고 네트워크와 모델 응답 편차가 있다. Redis 대기, 원본 저장, 임베딩, 묶음 편입은 측정하지 않아 평시 5초·대규모 10초 목표는 이 결과로 판단할 수 없다.

### QA-200 재현

저장소 루트에서 아래 입력 두 개를 한 번 만든 뒤 같은 파일을 두 버전에서 사용한다. `groupCases`를 비워 군집화 호출을 분리한다. `GMS_KEY`를 환경으로 제공하며 실제 크레딧을 사용한다. 각 버전은 별도 출력 디렉터리를 사용한다.

```bash
export INPUT_DIR="$(mktemp -d)"
node --input-type=module <<'JS'
import { readFileSync, writeFileSync } from 'node:fs'
const load = name => JSON.parse(readFileSync('scripts/question-evaluation/' + name + '.json'))
const save = (name, chats) => writeFileSync(process.env.INPUT_DIR + '/' + name + '.json',
  JSON.stringify({ chats, groupCases: [] }))
save('intent', [...load('qa-180-intent').chats, ...load('qa-200-intent').chats])
save('topics', load('topics').flatMap(t => t.chats)
  .map((text, i) => ({ id: String(i), text, isQuestion: i % 8 < 6 })))
JS
```

각 버전의 루트에서 실행한다. 첫 세 파일은 합산하고 마지막 파일은 따로 집계한다.

```bash
export OUT="$(mktemp -d)"
for run in intent1 intent2 intent3 topics1; do
  (cd backend && ./gradlew evaluateQuestions --args="$INPUT_DIR/${run%?}.json $OUT/$run.json gms") || break
done
node --input-type=module <<'JS'
import { readFileSync } from 'node:fs'
import { scoreEvaluation } from './scripts/question-evaluation/score.mjs'
const read = path => JSON.parse(readFileSync(path + '.json'))
for (const [name, n] of [['intent', 3], ['topics', 1]]) {
  const data = read(process.env.INPUT_DIR + '/' + name)
  const times = []
  let tp = 0, fp = 0, fn = 0
  for (let i = 1; i <= n; i++) {
    const report = read(process.env.OUT + '/' + name + i)
    if (report.mode !== 'gms') throw Error('실제 GMS 결과만 사용')
    const q = scoreEvaluation(data, { questions: report.questions, placements: [] }).questions
    tp += q.truePositives
    fp += q.falsePositives
    fn += q.falseNegatives
    times.push(...report.calls.map(c => c.latencyMs))
  }
  times.sort((a, b) => a - b)
  console.log(name, { tp, fp, fn, precision: tp / (tp + fp), recall: tp / (tp + fn),
    calls: times.length, p95Ms: times[Math.ceil(times.length * 0.95) - 1] })
}
JS
```

---

## QA-180 · 경품 응모가 질문 목록 상단을 차지한 이유

아래는 QA-200 적용 전의 리허설과 당시 판별 기준을 기록한 것이다.

[이슈 #180](https://github.com/ssafy16-team12/qkok/issues/180) · [판별 단계](../requirements/SPEC.md#97-질문-추출묶기) · [질문끼리 묶는 단계](question-clustering.md)

### 어떤 문제가 있었나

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

### 어디에서 막았나

- [규칙](../../backend/src/main/java/com/team12/platform/question/classifier/QuestionRuleClassifier.java)은 기호뿐인 입력을 제외하고 물음표와 의문형 어미를 먼저 확인한다. “소리 잘 들려요?”는 질문이다. 공백과 끝 장식을 고려해 문장 전체가 명확한 응모나 반응일 때만 후보 등록을 생략한다. “받고 싶어요”와 달리 “발표 자료 받고 싶어요”에는 구체적인 대상이 있다.
- [판별 프롬프트](../../backend/src/main/java/com/team12/platform/question/classifier/GmsQuestionModels.java)는 답변·자료·진행 조치가 필요한지 먼저 판별한다. 응모와 문의가 섞여도 문의를 살린다. 경품이 열렸다는 이유로 잡담과 질문을 모두 버리면 “응모 방법 알려주세요”까지 놓친다.
- 실시간 소비와 구간 복구는 같은 규칙을 쓴다. 제외한 채팅도 원본 저장과 경품 판정에는 남는다. 기존 질문 행은 소급 삭제하지 않는다. 실제 질문끼리 서로 다른 묶음에 들어가는 문제는 [동시 입력과 재계획 시험](question-clustering.md#같은-질문이-한꺼번에-들어올-때)에서 별도로 측정했다.

### 실제 GMS 판별 시험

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

### 재현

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
