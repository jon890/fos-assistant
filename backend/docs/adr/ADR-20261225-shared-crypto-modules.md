## ADR-20261225 / shared-crypto-modules: 공통 코드 `shared` 와 `crypto` 를 Gradle 모듈로 떼고, 다음 기능은 부르는 패키지가 모두 아래 모듈에 있을 때 나눈다

- **status**: `accepted`
- Date: 2026-12-25
- **decision-type**: `architecture`
- **보완하는 결정**: [ADR-20261205 / admin-module-split](../../../docs/adr/ADR-20261205-admin-module-split.md) 이 "기능 코드 전체" 로 둔 `core` 에서 공통 코드를 뗀다. `admin` 과 `app` 의 경계는 그대로다. [ADR-20261202 / package-layer-direction](ADR-20261202-package-layer-direction.md) 의 층 순서도 그대로다.
- **대체된 부분**: `crypto` 를 따로 모듈로 두는 결정과 「대안 기각」 의 둘째는 사용자 결정(2026-12-26)으로 바뀌었다. `crypto` 패키지는 `shared` 모듈에 합치고 패키지 이름은 그대로 둔다. `shared` 와 `user` 가 `crypto` 를 부르지 못하는 것은 컴파일 대신 구조 규칙이 지킨다. 같은 날 `quality` 를 `core` 위의 모듈로 뗐다. 아래 본문은 결정할 때의 기록이다.
- **현재 규칙의 원본**: 모듈의 의존은 `backend/build.gradle.kts`, 모듈마다 두는 것은 [`code-architecture.md`](../code-architecture.md) 의 「디렉터리 배치」 가 갖는다.

### 결정

**최상위 패키지 `shared` 와 `crypto` 를 각각 Gradle 모듈로 둔다. `crypto` 는 `shared` 에, `core` 는 `shared`, `crypto`, `user` 에 의존한다.**

- 패키지 이름은 바꾸지 않는다. 구조 규칙과 기준 파일, 설정의 prefix 가 그대로 맞는다.
- 계약에서 만드는 응답 record 는 패키지가 `shared.contract` 이고 `shared.error` 가 쓰므로 `shared` 가 만든다. 계약을 읽는 검사 도구도 `shared` 의 testFixtures 에 둔다.
- 설정 파일과 Flyway 파일은 `core` 에 남긴다. 실행 파일 하나에 하나만 있고, 적용한 파일의 경로를 여러 검사가 읽는다.
- 테스트는 코드를 따라 옮긴다. 다른 기능이나 `core` 의 리소스를 함께 쓰는 테스트는 `core` 에, Spring 컨텍스트를 띄우는 테스트는 `app` 에 남긴다.
- 모듈의 라이브러리 목록은 지금처럼 모든 모듈이 함께 받는다. 모듈마다 줄이는 것은 이 결정에 넣지 않는다.

### 순서

사용자 결정(2026-12-25)은 공통부터 `shared`, `crypto`, `user`(`people` 포함), 그다음 `mcp`, `browser` 다. PR 하나가 한 단계를 맡는다.

다음 모듈은 아래를 모두 채울 때 나눈다.

1. 그 기능이 부르는 패키지가 모두 이미 아래 모듈에 있다. 아니면 먼저 port 나 이동으로 의존을 끊는다. Gradle 모듈은 서로 부를 수 없다.
2. 앞 단계의 PR 이 머지됐고 main 의 전체 CI 가 통과했다.
3. 그 기능의 빈, 엔티티, 설정을 옮긴 뒤에도 찾는지 보는 테스트가 있다.

2026-12-25 의 import 로 본 상태는 이렇다.

| 기능 | 부르는 패키지 | 조건 1 |
| --- | --- | --- |
| `user` | `shared` | 채웠다. `people` 없이 `user` 만 모듈로 뗐고, `shared` 에만 의존한다 |
| `people` | `agent`, `hermes`, `chat`, `memory`, `mcp` 를 비롯한 기능 열둘과 `shared` | 채우지 못했다. 그대로는 `user` 와 한 모듈에 둘 수 없다 |
| `browser` | `shared`, `crypto`, `user`, `runtime`, `worklog` | `user`, `runtime`, `worklog` 가 먼저다 |
| `mcp` | `browser` 를 비롯한 기능 열하나와 `shared` | 채우지 못했다. `mcp` 가 `browser` 를 부르므로 `browser` 가 먼저다 |

### 맥락

- `core` 에 자바 파일 2,926개가 있어 한 줄을 고쳐도 모듈 전체의 컴파일과 단위 테스트가 대상이 된다.
- `shared` 는 다른 기능을 부르지 않고 `crypto` 는 `shared` 만 부른다. 의존을 끊는 일 없이 옮길 수 있는 것이 이 둘이다.
- 모듈 이름을 손으로 적은 검사 목록이 여럿이다. 목록에서 빠지면 검사는 실패하지 않고 범위만 줄어든다. 그래서 `test/repo/backend-modules.test.ts` 가 `settings.gradle.kts` 와 목록을 대조하고, `ArchitectureRulesTest` 가 모듈마다 클래스를 읽었는지 본다.

### 대안 기각

- **기능 전부를 한 번에 나눈다**: 서로 부르는 짝은 없지만 층이 서른 개가 넘어 모듈도 그만큼 는다. 이동 하나가 모든 작업 브랜치와 충돌한다.
- **공통 코드를 모듈 하나로 묶는다**: `crypto` 는 엔티티와 저장소를 가진 기능이다. `shared` 와 묶으면 `shared` 가 다른 기능을 모른다는 규칙을 컴파일이 지키지 못한다.
- **`core` 가 두 모듈을 api 로 다시 내보낸다**: 위 모듈의 선언이 짧아지지만 무엇에 의존하는지 빌드 파일에 드러나지 않는다. `admin` 과 `app` 이 직접 적는다.

### 결과

- `shared` 가 `crypto` 나 기능을 부르거나 `crypto` 가 기능을 부르면 컴파일이 실패한다.
- 실행 파일은 하나 그대로이고 그 안의 jar 가 둘 늘어난다.
- CI 의 job 수는 그대로다. 두 모듈의 테스트는 `core` 와 같은 job 에서 돈다.
