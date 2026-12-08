# 코드와 검증 규칙

- Java는 [네이버 Java 코딩 컨벤션](https://github.com/naver/hackday-conventions-java)을 따릅니다. Gradle은 고정 커밋의 Checkstyle 규칙을 내려받아 SHA-256을 검증하고 `build`에서 적용합니다.
- Vue는 [Vue Style Guide](https://vuejs.org/style-guide/)를 참고하고 ESLint와 Prettier로 검사합니다. `npm run format`으로 포맷을 맞출 수 있습니다.
- 공통 문자 인코딩과 줄 끝은 [EditorConfig](../../.editorconfig)로 설정합니다. 요구사항 원본은 Git의 줄 끝 정규화에서 제외합니다.
- 커밋 유형과 범위는 [Conventional Commits](https://www.conventionalcommits.org/)를, PR 검토는 [Google Engineering Practices](https://google.github.io/eng-practices/)를 따릅니다. 팀 절차는 [기여 안내](../../CONTRIBUTING.md)를 참고합니다.
