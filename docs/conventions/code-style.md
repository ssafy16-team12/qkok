# 코드와 검증 규칙

- Java는 [네이버 Java 코딩 컨벤션](https://github.com/naver/hackday-conventions-java)을 따릅니다. Gradle은 고정 커밋의 Checkstyle 규칙을 내려받아 SHA-256을 검증하고 `build`에서 적용합니다.
- Vue는 [Vue Style Guide](https://vuejs.org/style-guide/)를 참고하고 ESLint와 Prettier로 검사합니다. `npm run format`으로 포맷을 맞출 수 있습니다.
- 공통 문자 인코딩과 줄 끝은 [EditorConfig](../../.editorconfig)로 설정합니다. 요구사항 원본은 Git의 줄 끝 정규화에서 제외합니다.
- 커밋 유형과 범위는 [Conventional Commits](https://www.conventionalcommits.org/)를, PR 검토는 [Google Engineering Practices](https://google.github.io/eng-practices/)를 따릅니다. 팀 절차는 [기여 안내](../../CONTRIBUTING.md)를 참고합니다.

## 터미널에서 포맷과 검사

프런트엔드는 `frontend/`에서 의존성을 설치한 뒤 다음 명령을 실행합니다. Prettier는 포맷을 맞추고, ESLint는 자동 수정 가능한 항목을 고칩니다.

```bash
npm run format
npm run lint -- --fix
```

포맷을 검사만 하려면 `npm run format:check`, 린트를 검사만 하려면 `npm run lint`를 실행합니다. Windows PowerShell에서는 `npm.cmd`로 같은 명령을 실행할 수 있습니다.

Java는 `backend/`에서 Spotless를 실행합니다. Spotless는 고정 커밋의 [네이버 Eclipse 포맷 설정](https://github.com/naver/hackday-conventions-java/blob/40808b6a9360705c195c08936003217654e24d2d/rule-config/naver-eclipse-formatter.xml)과 네이버 import 그룹 순서를 사용해 메인·테스트 Java 소스를 정리합니다.

```bash
./gradlew spotlessApply
./gradlew spotlessCheck checkstyleMain checkstyleTest
```

Windows PowerShell에서는 다음 명령을 실행합니다.

```powershell
.\gradlew.bat spotlessApply
.\gradlew.bat spotlessCheck checkstyleMain checkstyleTest
```

`spotlessApply`는 소스 파일을 수정합니다. 변경을 검토한 뒤 커밋합니다. `spotlessCheck`는 소스 파일을 그대로 두고 포맷을 검사합니다. Checkstyle은 이름, 코드 구조 등 규칙 위반을 보고하므로 결과에 맞춰 수정합니다. `build`와 백엔드 CI에서는 포맷과 Checkstyle을 함께 검사합니다.
