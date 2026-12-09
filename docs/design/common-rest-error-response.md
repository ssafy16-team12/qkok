# REST 공통 오류 응답 설계

REST API는 요청 실패를 HTTP 상태와 JSON `{code, message}`로 전달합니다. 프런트엔드는 분기가 필요할 때 `code`를 사용하고, 사용자에게 안내할 때 `message`를 사용합니다. 공개 응답의 기본 계약은 SPEC 8.1을 따릅니다. [상세 SPEC 8.1](../requirements/SPEC.md#81-공통-규약-추천)

## 담당 범위

| 담당 | 역할 |
| --- | --- |
| COMMON | REST 응답 객체와 API 프로필의 공통 예외 처리기를 제공합니다. 입력을 읽거나 검증하는 과정의 오류와 예상 밖 서버 오류를 공통 형식으로 변환합니다. |
| A · 채팅·알림 | WebSocket의 연결·구독·채팅 접수 오류에는 SPEC 8.3의 채팅 계약을 적용합니다. 알림 조회 등 REST API는 공통 오류 응답을 사용합니다. |
| B · 인증·행사·질문 | 인증과 행사 역할·상태를 판단합니다. Spring Security 필터에서 발생하는 인증·인가 오류는 보안 진입점에서 같은 응답 형식을 사용하도록 연결합니다. |
| C · 경품·쿠폰·현황판 | 재고 부족, 중복 쿠폰, 추첨 대기 같은 실패 조건과 해당 응답 코드·헤더를 도메인 계약에서 정합니다. |

[파트 분담](../conventions/team-responsibilities.md) · [백엔드 개발 가이드](../conventions/backend-development-guide.md#의존성-트랜잭션과-예외)

## 큐콕 REST 오류 코드

| HTTP | 응답 코드 | 언제 반환하는지 | 적용 위치 |
| --- | --- | --- | --- |
| 400 | `VALIDATION_FAILED` | 요청 형식·필수값·길이 등 입력 조건을 위반한 경우 | 공통 REST 오류 처리기 |
| 401 | `UNAUTHENTICATED` | 로그인이 필요한 요청에서 사용자를 인증할 수 없는 경우 | 인증 진입점 |
| 403 | `FORBIDDEN` | 인증된 사용자의 역할로 해당 동작을 할 수 없는 경우 | 각 기능의 권한 검사 |
| 403 | `NOT_JOINED` | 행사에 입장해야 하는 요청에서 입장 기록이 없는 경우 | 행사 입장 권한 검사 |
| 404 | `NOT_FOUND` | 대상이 없거나, 권한에 따라 대상의 존재를 숨겨야 하는 경우 | 각 기능의 조회·권한 검사 |
| 409 | `INVALID_STATE` | 현재 상태에서 해당 동작을 수행할 수 없는 경우 | 각 기능의 상태 검사 |
| 409 | `ACTIVE_FIRST_COME_EXISTS` | 방에 진행 중인 선착순이 이미 있는 경우 | 선착순 경품 기능 |
| 409 | `DUPLICATE_COUPON` | 같은 입력 코드가 이미 등록된 경우 | 쿠폰 등록 기능 |
| 413 | `FILE_TOO_LARGE` | 쿠폰 이미지가 허용 크기를 초과하는 경우 | 쿠폰 업로드 |
| 429 | `RATE_LIMITED` | REST 요청이 적용 중인 요청 한도를 넘은 경우 | 요청 제한을 적용하는 경로 |
| 500 | `INTERNAL_SERVER_ERROR` | REST 요청 처리 중 예상 밖 서버 오류가 발생한 경우 | 공통 REST 오류 처리기 |
| 503 | `DRAW_NOT_READY` | 랜덤 마감 뒤 채팅 저장이 끝나기 전에 추첨을 요청한 경우. `Retry-After`를 함께 전달합니다. | 추후 구현인 호스트 수동 추첨 API `PRIZE-13` |

현재 공통 처리기는 **`VALIDATION_FAILED`와 `INTERNAL_SERVER_ERROR`**를 생성합니다. 나머지 응답 코드는 해당 진입점과 기능에서 실패 조건을 판단해 같은 `{code, message}` 형식으로 연결합니다. [상세 SPEC 8.1](../requirements/SPEC.md#81-공통-규약-추천) · [REST 엔드포인트](../requirements/SPEC.md#82-rest-엔드포인트-api-컨테이너)

- `VALIDATION_FAILED`는 확인할 수 있는 입력 필드 이름을 메시지에 포함합니다. 예를 들어 `title 필드를 확인해 주세요.`로 안내합니다. 안전하게 특정할 필드가 없으면 `요청 형식을 확인해 주세요.`로 안내합니다.
- `INTERNAL_SERVER_ERROR`는 `요청 처리 중 오류가 발생했습니다.`로 안내합니다. 응답에는 내부 오류 원문·스택·입력값을 담지 않습니다.

## 코드 구성

1. `common.exception.ApiErrorResponse`를 `record ApiErrorResponse(String code, String message)`로 정의합니다. HTTP 상태는 실제 응답 상태에 표시합니다.
2. `common.exception.ApiExceptionHandler`에 `@RestControllerAdvice`와 `@Profile("api")`를 적용합니다. 입력 오류에 큐콕 오류 코드와 메시지를 붙입니다.
3. 예상 밖 예외는 공통 500 응답으로 처리합니다. 도메인 전용 Advice가 있으면 공통 처리기보다 먼저 적용합니다. 기존 HTTP 상태와 응답 헤더를 보존합니다.
4. 오류 메시지는 서버가 정한 문구와 신뢰할 수 있는 필드 이름으로 구성합니다. 외부 입력값, JWT, 쿠폰 코드, 예외 원문과 내부 스택은 응답이나 공통 오류 로그에서 제외합니다.

`@Valid`의 DTO 길이·필수 조건 검증에는 Spring Boot의 Validation 스타터를 사용합니다. 버전은 기존 Boot BOM으로 관리합니다. 도메인 전용 예외 매핑은 해당 기능의 HTTP 계층에 둡니다. [백엔드 의존성](../../backend/build.gradle)

## 완료 조건과 테스트

| 검증 | 기대 결과 |
| --- | --- |
| 올바른 요청 | 기존 정상 응답의 상태와 본문이 유지됩니다. |
| 잘못된 JSON·누락된 값·타입이 다른 값·Bean Validation 실패 | HTTP 400과 `{code, message}`를 반환합니다. 안전하게 식별한 입력 필드 이름이 메시지에 표시됩니다. |
| 예상 밖 예외·반환값 검증 실패 | HTTP 500과 일반화된 메시지를 반환합니다. 응답에서 내부 예외 메시지와 원래 입력값의 노출이 없어야 합니다. |
| 기존 HTTP 오류 의미 | 기존에 결정된 HTTP 상태와 응답 헤더가 유지되는지 확인합니다. |
| 프로필 격리 | API에만 공통 REST 예외 처리기가 등록됩니다. Chat·Worker 단독 실행에는 등록되지 않습니다. |

테스트용 컨트롤러에서 MockMvc로 실제 HTTP 상태·JSON·헤더를 검증하고, 기존 역할별 테스트와 백엔드 빌드를 실행합니다. [검증 가이드](../conventions/backend-development-guide.md#테스트와-코드-스타일)
