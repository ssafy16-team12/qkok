# ADR 0001 개발 환경의 초기 버전 조합

## 결정

Java 21에 Spring Boot 4.1.3, Spring AI 2.0.3, Gradle Wrapper 9.5.1을 사용합니다. 프런트엔드는 Node.js 24와 Vue 3.5, Vite 7을 사용합니다. 직접 의존성은 버전을 고정하고 npm 잠금 파일을 관리합니다.

## 근거

Spring Boot 4.1과 Spring AI 2.0은 상세 SPEC의 호환 후보에 포함된 조합입니다. Java 21을 유지하면서 해당 버전의 Gradle을 사용할 수 있습니다. Node.js 24는 선택한 Vite와 Vitest의 지원 범위에 속합니다.

외부 모델과 운영 배포 계정에 의존하지 않고 로컬 개발과 검증을 시작할 수 있도록 로컬 DB·Redis·객체 저장소와 테스트용 AI 모델을 제공합니다.

[Spring AI 호환 안내](https://docs.spring.io/spring-ai/reference/2.1-SNAPSHOT/upgrading/spring-ai-2-1.html) · [Gradle Java 호환표](https://docs.gradle.org/current/userguide/compatibility.html) · [Vue 시작 안내](https://vuejs.org/guide/quick-start)
