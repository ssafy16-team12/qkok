# 백엔드 개발 가이드

백엔드는 Java 21의 단일 Gradle 프로젝트입니다. API·Chat·Worker는 같은 Spring Boot 이미지에서 실행하며, 도메인 코드를 공유합니다. 작업을 시작할 때 [상세 SPEC](../requirements/SPEC.md), [기능명세서](../requirements/기능명세서.md), 이 가이드와 해당 Issue의 완료 조건을 확인합니다. 세부 구현 선택과 SPEC 갱신·공유는 [공통 규칙](../../AGENTS.md#세부-구현과-spec-변경)을 따릅니다. 예를 들어 동일한 결과와 정렬 순서를 제공하는 조회 방법은 담당자가 바꿀 수 있습니다. SPEC에 기존 방식이 적혀 있으면 해당 설명도 갱신하고 팀원에게 공유합니다.

Codex와 Claude Code 등 저장소를 읽을 수 있는 AI에는 작업 시작 시 [AGENTS.md](../../AGENTS.md)와 이 가이드를 먼저 읽도록 요청합니다. 팀원 승인, PR 조건과 검증 기준은 같은 협업 절차를 따릅니다. Claude Code 2.1.277 이상은 기본 설정에서 작업 디렉터리와 그 상위 경로에 `CLAUDE.md`, `.claude/CLAUDE.md`, `CLAUDE.local.md`가 없으면 `AGENTS.md`를 읽습니다. `/memory`에서 로딩을 확인하고, 버전이나 개인 설정으로 로딩되지 않으면 작업 프롬프트에서 해당 파일을 읽도록 지정합니다. [Claude Code 프로젝트 지침](https://code.claude.com/docs/en/memory#agentsmd)

## 패키지 구조

`backend/src/main/java/com/team12/platform/` 아래에서 코드를 기능 단위로 나눕니다. Git에 빈 경로를 보존하는 `.gitkeep`은 첫 소스 파일을 넣을 때 제거합니다. 앱 설정과 마이그레이션은 `src/main/resources/`, 테스트는 `src/test/java/com/team12/platform/`에 둡니다.

~~~text
com.team12.platform
├── PlatformApplication.java
├── common
│   ├── config
│   ├── security
│   └── exception
├── auth
│   ├── api
│   ├── service
│   └── repository
├── room
│   ├── api
│   ├── service
│   └── repository
├── chat
│   ├── ws
│   ├── lua
│   └── relay
├── persist
├── giveaway
│   ├── api
│   ├── selection
│   ├── coupon
│   ├── service
│   └── repository
├── question
│   ├── api
│   ├── classifier
│   ├── answer
│   ├── service
│   └── repository
├── notify
│   ├── api
│   ├── push
│   ├── service
│   └── repository
└── ops
~~~

| 패키지 | 책임과 배치 기준 |
| --- | --- |
| `common` | `config`는 여러 도메인이 사용하는 기술 설정, `security`는 공통 보안 구성, `exception`은 공통 오류 응답과 전송 계층의 예외 변환을 담당합니다. JWT 사용 흐름, 행사 입장 권한, 경품 검증 규칙은 각각의 도메인에 둡니다. |
| `auth` | `api`는 인증 요청, `service`는 로그인·인가 유스케이스, `repository`는 사용자·인증 상태의 저장과 조회를 담당합니다. |
| `room` | 행사 개설·입장·상태 관리를 담당합니다. `api`는 요청 처리, `service`는 입장과 상태 전이, `repository`는 행사·참여 데이터 접근을 맡습니다. |
| `chat` | `ws`는 STOMP 설정·연결 인증·수신 핸들러, `lua`는 채팅 접수와 관련 Redis Lua의 호출, `relay`는 방별 Stream 읽기와 실시간 전파를 담당합니다. 채팅 영속화의 실행 루프는 `persist`에 둡니다. |
| `persist` | 채팅의 순차 저장·커서 갱신·Stream 정리와 저장 단계의 실행 흐름을 담당합니다. 선착순 판정과 쿠폰 배정은 `giveaway`의 로직을 호출합니다. |
| `giveaway` | `api`는 경품 HTTP 요청, `selection`은 선착순·랜덤 판정, `coupon`은 쿠폰 유효성·재고·배정, `service`는 유스케이스 조정, `repository`는 데이터 접근을 맡습니다. |
| `question` | `api`는 질문 조회와 호스트 요청, `classifier`는 AI 분석과 군집 편입 실행, `answer`는 답변 상태 전이, `service`는 공유 유스케이스, `repository`는 질문·군집 등 데이터 접근을 담당합니다. |
| `notify` | `api`는 알림 조회, `push`는 Web Push 발송 실행, `service`는 알림 생성, `repository`는 알림·구독 데이터 접근을 담당합니다. |
| `ops` | Redis 장애 등 운영·복구 유스케이스를 담당합니다. 실제 실행 경로와 권한은 해당 운영 작업을 설계할 때 정합니다. |

## 명명과 계층별 책임

| 유형 | 명명 기준 | 책임 |
| --- | --- | --- |
| REST Controller | `*Controller` | HTTP 요청 매핑, 입력 검증, 인증 주체 전달, 응답 구성 |
| Service | `*Service` | 도메인 규칙과 유스케이스 조정, 트랜잭션 경계 설정 |
| Repository | `*Repository` | 저장·조회와 데이터 접근 구현 |
| WebSocket Handler | `*Handler` | STOMP 프레임 수신, 전송 형식 변환, 서비스 호출 |
| Worker 실행 컴포넌트 | `*Worker` | 큐·Stream·스케줄러의 입력 소비와 처리 실행 |
| 전송 DTO | `*Request`, `*Response` | HTTP DTO는 해당 `api`, WebSocket DTO는 `chat.ws`에 배치. 단순 불변 DTO에는 Java `record`를 우선 사용 |

REST 요청 DTO는 해당 기능의 `api` 패키지에서 타입마다 별도 `.java` 파일로 정의합니다. 필드가 하나인 요청에도 같은 기준을 적용합니다. [행사 생성 요청 예시](../../backend/src/main/java/com/team12/platform/room/api/CreateRoomRequest.java)

| 권장 배치 | 피할 배치 |
| --- | --- |
| `giveaway.api.GiveawayController` → `giveaway.service.GiveawayService` | 컨트롤러가 당첨 정원 계산과 쿠폰 잠금 쿼리를 직접 실행 |
| `GiveawayCreateRequest`는 `giveaway.api`, STOMP 접수 메시지는 `chat.ws` | DB 엔티티나 Repository 조회 결과를 그대로 HTTP·STOMP 응답에 노출 |
| `persist`와 `giveaway.api`가 필요한 경품 유스케이스를 `giveaway`의 공개 서비스로 호출 | API와 Worker에 당첨·쿠폰 배정 로직을 각각 복제하거나 `common`으로 이동 |
| 공통 기술적 예외 변환은 `common.exception`, 재고 부족 표현은 `giveaway` | 여러 도메인에서 재고 부족 판단이나 HTTP 상태를 각자 다시 정의 |

## 의존성, 트랜잭션과 예외

- 실행 진입점은 도메인 서비스에 의존하고, 서비스는 필요한 저장소를 사용합니다. 공유 서비스가 Controller, WebSocket Handler, Worker 실행 컴포넌트에 의존하면 Profile 조합에 따라 주입이 깨질 수 있습니다.
- 다른 도메인의 기능은 해당 도메인의 공개 서비스를 통해 호출합니다. 다른 도메인의 Repository나 내부 구현을 직접 참조하면 규칙이 여러 호출자에 퍼집니다. 상호 호출이 필요해 보이면 책임과 호출 방향부터 검토하고, 공통 인터페이스나 다른 담당자의 도메인에 영향을 주는 변경은 담당자와 확인합니다.
- 여러 쓰기를 함께 확정해야 하는 유스케이스는 이를 조정하는 서비스에서 `@Transactional` 경계를 정합니다. 예를 들어 당첨, 쿠폰 배정, 알림 기록은 SPEC의 원자적 커밋 조건에 묶입니다. API와 Persister가 같은 판단·배정 코드를 사용하더라도 호출 흐름 전체의 트랜잭션 경계는 SPEC과 테스트로 확인합니다. 외부 발송과 재시도는 해당 흐름의 SPEC을 따릅니다.
- 도메인 예외는 상태와 오류 의미를 도메인에 보존합니다. 공통 HTTP 변환이 필요하면 `common.exception`의 `@RestControllerAdvice`에 `api` Profile을 적용합니다. 공개 오류 형식은 상세 SPEC 8.1의 결정 상태를 유지합니다. 토큰·쿠폰 코드·개인정보·내부 스택을 응답이나 로그에 노출하지 않습니다.

## 실행 역할과 Spring Profile

| 실행 역할 | 활성 Profile | 전용 컴포넌트 |
| --- | --- | --- |
| API | `api` | REST Controller와 REST 오류 처리에 `@Profile("api")` |
| Chat | `chat` | WebSocket 설정·핸들러 및 채팅 전파에 `@Profile("chat")` |
| Worker | `persister,classifier,push` | 저장 실행에 `persister`, AI 분석 실행에 `classifier`, Web Push 발송 실행에 `push`를 각각 적용 |

Profile을 선언하지 않은 Bean은 다른 실행 역할에도 등록될 수 있습니다. 역할 전용 작업은 해당 Profile의 진입점에서 시작하게 합니다. Service와 Repository의 Profile은 실제 사용 역할과 의존성에 맞추며, 공유 로직이 역할 전용 Bean을 요구하지 않는지 API·Chat·Worker 각각에서 확인합니다.

- Worker 실행 환경에서 `SPRING_MAIN_WEB_APPLICATION_TYPE=none`을 주입합니다. 개별 역할의 Profile 파일에 웹 서버 비활성화를 넣으면 여러 Profile을 함께 켤 때 웹 역할에도 영향을 줄 수 있습니다.
- Flyway 기본값은 비활성입니다. 마이그레이션 담당 API 인스턴스 한 곳에만 `FLYWAY_ENABLED=true`를 주입합니다. 공통 설정에 활성 값을 넣거나 API 여러 곳에 같은 마이그레이션 플래그를 배포하면 실행 범위가 넓어집니다.
- 로컬 AI는 `local & classifier`에서만 등록됩니다. 운영 환경에서는 `local`을 활성화하지 않습니다. 운영 모델과 임계값은 담당자가 설계·검증한 뒤 결정합니다.

## Lombok 사용 기준

Lombok은 컴파일 시점에 반복되는 Java 코드를 생성합니다. 필요한 동작을 기준으로 애노테이션을 선택하고, 단순 불변 DTO에는 Java `record`를 우선 사용합니다. `@Data`처럼 여러 기능을 묶는 애노테이션은 생성되는 메서드가 모두 필요한 타입에 사용합니다.

| 용도 | 적용 기준 |
| --- | --- |
| 생성자 주입 | Service·Controller·Repository 등 Spring 컴포넌트의 필수 의존성을 `final` 필드로 두고, 대입만 하는 생성자는 `@RequiredArgsConstructor`로 생성합니다. 기존 생성자를 바꿀 때는 접근 범위와 인자 순서를 유지합니다. 주입 대상 지정, 검증 또는 추가 초기화가 필요한 생성자는 직접 작성합니다. |
| 필드 접근 | 외부에서 읽거나 변경해야 하는 필드에 `@Getter`나 `@Setter`를 적용합니다. 상태 전이와 검증은 의미가 드러나는 메서드에 둡니다. |
| 객체 생성 | 선택 인자가 많아 호출부에서 이름이 필요하면 `@Builder`를 사용합니다. 생성 시 검증이 필요하면 그 검증을 담당하는 생성자나 팩터리 메서드에 적용합니다. |
| 로그 | 클래스에서 로그를 남길 때 `@Slf4j`로 로거를 선언합니다. 로그에는 경로 패턴이나 상태처럼 기록이 허용된 값만 전달합니다. |
| 값 비교와 디버깅 | 값 비교가 필요한 타입에 `@EqualsAndHashCode`로 비교 대상을 지정합니다. `@ToString`이 필요하면 `onlyExplicitlyIncluded = true`로 노출 가능한 필드를 명시합니다. |

패키지 범위 생성자는 `@RequiredArgsConstructor(access = AccessLevel.PACKAGE)`로 표현합니다. [Repository 예시](../../backend/src/main/java/com/team12/platform/room/repository/RoomRepository.java)

## 테스트와 코드 스타일

- 테스트 경로는 검증 대상 소스 패키지와 대응시키고 클래스명은 `*Test`로 작성합니다. 예를 들어 `question/classifier`의 로컬 모델 테스트는 테스트 소스의 같은 패키지에 둡니다. 애플리케이션 전체 역할 테스트는 루트 패키지에 둡니다.
- 역할별 Bean을 추가하는 PR에는 해당 역할에서 등록되는 경우와 다른 역할에서 등록되지 않는 경우를 모두 검증합니다. 공유 Service에는 실제 사용 역할의 주입 검증을, 새 Controller·WebSocket·Worker에는 해당 진입점의 등록과 동작 검증을 추가합니다.
- 현재 구조 테스트는 API·Chat의 웹 서버 기동과 로컬 모델 미등록, Worker의 웹 서버 미기동, 로컬 모델의 활성 조합, Flyway 적용 범위를 확인합니다. CI의 인프라 테스트는 실제 PostgreSQL에서 지정 API의 Flyway 이력과 pgvector, Redis 연결을 확인합니다.
- 로컬 `backend/`에서 `./gradlew build`를 실행합니다. Windows PowerShell에서는 `.\gradlew.bat build`를 사용합니다. 인프라 통합 테스트는 PostgreSQL·Redis·MinIO가 준비되고 `TEAM12_RUN_INFRA_TESTS=true`일 때 실행됩니다. MinIO 테스트는 `MINIO_ROOT_USER`, `MINIO_ROOT_PASSWORD`(호스트 포트를 바꿨다면 `MINIO_HOST_PORT`)를 같은 터미널에 설정합니다. 기존 Backend CI가 이 환경을 준비합니다.
- [코드와 검증 규칙](code-style.md)에 따라 네이버 Java 코딩 컨벤션과 Checkstyle을 적용합니다. 주석은 이유·제약·주의할 상태를 설명할 때 작성합니다. JavaDoc은 공개 인터페이스의 부작용·예외·트랜잭션 같은 계약이 이름과 시그니처로 드러나지 않을 때 작성합니다. 복잡한 실행 흐름과 주요 기술 결정은 상세 설계 문서나 ADR에 기록합니다.

## 통합 Compose 설계 제안

현재 [로컬 개발 환경](../../infra/README.md)은 PostgreSQL·Redis·MinIO를 Compose로 실행합니다. 다음 제안은 API·Chat·Worker, Nginx, 프런트엔드까지 한 번에 검증할 환경을 위한 것입니다.

| 구성 방식 | 장점 | 고려 사항 |
| --- | --- | --- |
| 기존 `compose.yml`과 별도의 `compose.integration.yml`을 함께 사용 | 인프라 서비스 정의를 재사용하고 애플리케이션 통합 설정을 별도 파일에서 관리할 수 있습니다. | 두 파일의 경로는 기본 Compose 파일 기준입니다. 별도 프로젝트 이름으로 네트워크·볼륨을 구분하고, 동시에 실행하려면 호스트 포트도 분리해야 합니다. |
| 기존 `compose.yml`에 Compose Profile 추가 | 한 파일에서 기본 서비스와 선택 서비스의 구성을 확인할 수 있습니다. | 일상 개발·CI·통합 테스트 설정을 같은 파일에서 관리하게 됩니다. Compose Profile과 Spring Profile의 역할을 함께 구분해야 합니다. |

별도 통합 파일을 권장합니다. API·Chat·Worker는 한 번 빌드한 로컬 이미지를 공유하고, 컨테이너별 Spring Profile과 네트워크 주소를 주입합니다. Flyway는 API 한 곳에서 실행하고 Worker는 웹 서버를 비활성화합니다. PostgreSQL·Redis·MinIO는 기본 파일에서 재사용합니다. Nginx의 `/api`·`/ws` 및 프런트엔드 연결은 SPEC 8.1의 라우팅 원칙을 기준으로 별도 설계에서 확정합니다. 이번 변경의 검증 범위는 기존 Backend CI의 백엔드 역할과 인프라까지입니다.

[Docker Compose 파일 병합](https://docs.docker.com/compose/how-tos/multiple-compose-files/merge/) · [Compose Profile](https://docs.docker.com/compose/how-tos/profiles/) · [Spring Boot Profile](https://docs.spring.io/spring-boot/reference/features/profiles.html)
