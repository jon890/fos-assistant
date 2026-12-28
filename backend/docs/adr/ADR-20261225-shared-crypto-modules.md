## ADR-20261225 / shared-crypto-modules: 공통 코드를 Gradle 모듈로 먼저 떼고, 다음 기능은 의존이 풀린 뒤에 뗀다

**최상위 패키지 `shared` 와 `crypto` 를 `core` 에서 떼어 `shared` 모듈 하나에 둔다. 기능은 그것이 부르는 패키지가 모두 아래 모듈에 있을 때만 새 모듈로 뗀다.**

## 왜

`core` 하나에 자바 파일이 약 3,000개 있어, 한 줄을 고쳐도 모듈 전체의 컴파일과 단위 테스트가 대상이 된다.

Gradle 모듈은 서로 부를 수 없다. `shared` 는 다른 기능을 부르지 않고 `crypto` 는 `shared` 만 부른다.
그래서 의존을 끊는 일 없이 바로 옮길 수 있는 것이 이 둘이었다.

## 정한 것

- **모듈의 순서**: 아래부터 `shared`, `user`, `core`, `quality`, `admin`, `app` 이다. 위 모듈만 아래 모듈을 부른다.
- **`crypto` 의 자리**: 패키지 이름은 그대로 두고 `shared` 모듈에 합친다(사용자 결정 2026-12-26).
- **`crypto` 의 경계**: `shared` 패키지와 `user` 모듈은 `crypto` 를 부르지 못한다. 같은 모듈이거나 의존이 있어 컴파일은 막지 못하므로 구조 규칙이 막는다.
  규칙은 `SHARED_DOES_NOT_DEPEND_ON_DOMAINS`, `USER_USES_ONLY_SHARED`, `USER_MODULE_USES_ONLY_USER_AND_SHARED` 다.
  패키지 이름이 `user` 가 아닌 클래스도 `user` 모듈에 있으면 마지막 규칙이 본다.
- **패키지 이름**: 옮겨도 바꾸지 않는다. 구조 규칙과 설정의 prefix 가 그대로 맞는다.
- **계약 record**: `shared.contract` 패키지로 `shared` 모듈이 만든다. `shared.error` 가 쓰기 때문이다.
- **`core` 에 남는 것**: 설정 파일과 Flyway 파일이다. 실행 파일 하나에 하나만 있고 여러 검사가 그 경로를 읽는다.
- **테스트**: 코드를 따라 옮긴다. `core` 의 리소스를 쓰면 `core` 에, Spring 컨텍스트를 띄우면 `app` 에 둔다.
- **빠진 모듈 찾기**: `test/repo/backend-modules.test.ts` 가 모듈 목록을 대조한다. 목록에서 빠지면 검사가 실패하지 않고 범위만 줄기 때문이다.

### 다음 모듈을 떼는 조건

PR 하나가 한 단계를 맡고, 아래를 모두 채울 때 뗀다.

1. 그 기능이 부르는 패키지가 모두 아래 모듈에 있다. 아니면 port 를 두거나 코드를 옮겨 의존을 먼저 끊는다.
2. 앞 단계의 PR 이 머지됐고 main 의 전체 CI 가 통과했다.
3. 옮긴 뒤에도 그 기능의 빈, 엔티티, 설정을 찾는지 보는 테스트가 있다.

다음 차례는 `memory` 와 `browser` 이고 그다음이 `mcp` 다. 앞의 둘은 저장소 최상위 `tools/` 에 둔다([설계](../../../docs/features/memory/memory-runtime/design.md#tools-로-묶기)).
`browser` 는 `runtime` 과 `worklog` 를 부르므로 그 의존이 먼저다.
`mcp` 는 `browser` 를 비롯한 여러 기능을 부르므로 `browser` 보다 먼저 뗄 수 없다.

## 고르지 않은 방법

- **모든 기능을 한 번에 나누기**: 층이 서른 개가 넘어 모듈도 그만큼 늘고, 이동 하나가 모든 작업 브랜치와 충돌한다.
- **`crypto` 를 따로 모듈로 두기**: 처음에 이렇게 나눴다가 2026-12-26 사용자 결정으로 `shared` 모듈에 합쳤다.
- **`core` 가 아래 모듈을 다시 내보내기**: 위 모듈의 선언은 짧아지지만 무엇에 의존하는지 빌드 파일에 드러나지 않는다.

## 감수하는 점

- **`crypto` 의 경계를 컴파일이 지키지 않는다**: `shared` 가 `crypto` 를 불러도 컴파일은 된다. 구조 규칙 테스트가 돌아야 드러난다.
- **`core` 는 아직 크다**: 대부분의 기능이 남아 있어, 다음 모듈을 떼기 전까지 컴파일과 테스트의 범위가 크게 줄지 않는다.

## 기록

- **status**: `accepted`
- 날짜: 2026-12-25 사용자 결정. `crypto` 를 합치고 `quality` 를 뗀 것은 2026-12-26 이다.
- 코드: `backend/build.gradle.kts`, `backend/settings.gradle.kts`, `ArchitectureRulesTest`
- 모듈마다 두는 것: [백엔드 코드 구조](../code-architecture.md) 의 "디렉터리 배치"
- 함께 볼 결정: [admin-module-split](../../../docs/adr/ADR-20261205-admin-module-split.md), [package-layer-direction](ADR-20261202-package-layer-direction.md)
