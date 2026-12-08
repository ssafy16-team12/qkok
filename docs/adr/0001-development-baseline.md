# ADR 0001 개발 환경의 초기 버전 조합

## 배경

팀원마다 로컬 도구나 의존성 버전이 다르면 같은 커밋에서도 빌드와 테스트 결과가 달라질 수 있습니다. Java 21을 기준으로 백엔드의 빌드와 AI 모델 인터페이스를 함께 사용할 수 있는 조합이 필요합니다. 프런트엔드도 개발 서버, 빌드, 테스트를 팀원 PC와 CI에서 같은 Node.js 계열로 실행할 수 있어야 합니다.

## 결정과 근거

- **백엔드는 Java 21, Spring Boot 4.1.3, Spring AI 2.0.3을 사용합니다.** Boot에서 REST·WebSocket과 Spring Profile을 구성하고, Spring AI의 모델 인터페이스를 사용해 로컬 테스트 모델과 향후 외부 모델을 분리합니다. Boot 4.1은 Spring AI 2.0의 지원 범위에 있습니다. 두 BOM으로 관련 라이브러리 버전을 함께 관리해 모듈마다 버전을 조합하는 부담을 줄입니다. [백엔드 빌드 설정](../../backend/build.gradle) · [Spring AI 호환 안내](https://docs.spring.io/spring-ai/reference/getting-started.html)
- **Gradle Wrapper는 9.5.1로 고정합니다.** Gradle이 Java 21에서 실행되는 조합을 사용하고, 배포 파일 버전과 체크섬을 저장소에 기록합니다. 팀원 PC에 설치된 Gradle 버전과 관계없이 로컬과 CI에서 동일한 Gradle로 빌드하고 테스트할 수 있습니다. [Wrapper 설정](../../backend/gradle/wrapper/gradle-wrapper.properties) · [Gradle의 Java 호환표](https://docs.gradle.org/current/userguide/compatibility.html#java_runtime)
- **프런트엔드는 Node.js 24, Vue 3.5, Vite 7을 사용합니다.** Vue 화면을 Vite 개발 서버에서 실행하고, Vitest가 Vite 기반 설정으로 화면 테스트를 실행합니다. Node.js 24는 장기 지원 계열이며, 현재 프런트엔드 도구 조합을 설치하고 빌드와 테스트를 실행하는 공통 기준입니다. 직접 의존성 버전과 `package-lock.json`을 함께 기록하고 CI에서는 `npm ci`로 잠금 파일에 맞춰 설치합니다. [프런트엔드 설정](../../frontend/package.json) · [Node.js 릴리스](https://nodejs.org/en/about/previous-releases) · [Vite 7 요구사항](https://v7.vite.dev/guide/) · [npm ci](https://docs.npmjs.com/cli/commands/npm-ci/)
- **로컬에서는 Compose 인프라와 테스트용 AI 모델을 사용합니다.** PostgreSQL·Redis·MinIO를 개발 PC에서 실행하고, 테스트용 모델이 고정된 문장과 벡터를 반환하게 합니다. 외부 AI 계정 없이도 연동 코드와 처리 흐름을 재현할 수 있습니다. 실제 모델의 응답 형식, 벡터 차원과 분류 품질은 모델을 결정할 때 별도로 검증합니다. [로컬 개발 환경](../../infra/README.md)

## 변경 시 확인할 사항

버전을 고정하면 팀원이 같은 조합을 사용할 수 있고, 버전 업데이트는 별도 작업으로 관리해야 합니다. Boot나 Spring AI를 바꿀 때는 두 라이브러리의 호환성과 백엔드 빌드·테스트를 확인합니다. Node.js나 프런트엔드 의존성을 바꿀 때는 `npm ci`, 테스트, 프로덕션 빌드를 확인합니다.
