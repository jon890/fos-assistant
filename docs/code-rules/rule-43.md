# rule-43

고정된 formatter로 Java는 바뀐 파일을, JavaScript와 TypeScript는 저장소 전체를 검사한다.

검사: [spotlessCheck](../../backend/build.gradle.kts), [format:check](../../web/package.json), [포맷 회귀](../../test/spotless-jdt.test.ts)

같은 formatter 버전과 설정으로 변경 파일의 모양을 재현한다. 처음 고치는 파일은 전체가 포맷되므로 기능 변경과 포맷을 다른 커밋으로 나눈다.
Java 전체 적용은 명시적인 Gradle 옵션으로 하고, JavaScript와 TypeScript는 `pnpm --dir web format:write`로 전체를 고친다. 실행 절차는 [code-architecture.md](../../backend/docs/code-architecture.md)가 갖는다.
