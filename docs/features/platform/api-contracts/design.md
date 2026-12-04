# Control Plane API 계약 기술 설계

스펙: [`spec.md`](spec.md). 장기 결정은 [ADR-20261204 / api-contracts](../../../adr/ADR-20261204-api-contracts.md) 가 갖는다.

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | 저장소 최상위 `contracts/control-plane/` 에 진입 파일 `openapi.yaml` 과 영역 파일을 둔다. 첫 계약은 PR1 에서 springdoc 이 낸 문서를 한 번 받아 영역별로 나누고 다듬는다. Redocly CLI lint 가 경고 하나도 실패로 본다 |
| REQ2 | PR1 이 springdoc 의존성과 그 버전 줄을 지운다. 문서 경로는 보안 설정에서 따로 열지 않았으므로 의존성만 지우면 로그인한 요청은 404, 로그인하지 않은 요청은 401 을 받는다 |
| REQ3 | 백엔드 테스트 도구 `OpenApiResponseContract` 가 MockMvc 응답을 계약의 그 경로, 메서드, 상태 코드 스키마와 대조한다. 영역 PR 이 그 영역의 컨트롤러 테스트에 붙인다 |
| REQ4 | 웹 `pnpm contracts` 가 `openapi-typescript` 로 진입 파일에서 타입을 만든다. `callControlPlane` 호출이 `paths` 타입에서 응답 타입을 꺼내 쓴다. 영역 PR 이 그 영역의 `unknown` 과 직접 쓴 응답 타입을 바꾼다 |
| REQ5 | 백엔드 테스트 `ContractPathsTest` 가 Spring 의 요청 매핑 목록과 계약의 경로, 메서드 목록이 같은지 본다. PR1 에 넣는다 |
| REQ6 | 모든 영역의 1단계가 끝난 뒤 OpenAPI Generator Gradle 플러그인이 영역 파일마다 record 를 만든다. 패키지와 이름은 "인터페이스와 데이터" 의 2단계 절이 정한다 |
| REQ7 | PR 은 `contracts/changes/<이름>.<등급>.md` 조각을 더한다. CI 의 `quality` 잡이 조각 누락과 버전 직접 수정을 막는다. main 에 조각이 들어오면 `contract-version` workflow 가 GitHub App 토큰으로 버전 PR 을 열거나 고친다 |

## 책임과 경계

| 무엇 | 누가 갖는가 |
| --- | --- |
| API 모양의 원본 | `contracts/control-plane/`. 코드보다 먼저 고친다 |
| 계약을 읽는 기준과 변경 순서, 버전 규칙 | `contracts/README.md`. 이 설계가 정한 규칙을 PR1 이 옮겨 적는다 |
| 응답이 계약과 맞는지 | 백엔드 테스트. 운영 코드는 계약을 읽지 않는다 |
| 웹 타입 | 빌드할 때 계약에서 만든다. 저장소에 커밋하지 않는다(스펙 DECISION13) |
| `/internal` 의 소비자 쪽 | Hermes 플러그인(Python)은 타입을 만들지 않는다. [Hermes 계약 목록](../../../../hermes/docs/contract/INDEX.md) 은 Hermes core 의 동작을, 이 계약은 Control Plane 이 플러그인에게 내는 경로를 갖는다. 플러그인 테스트가 계약을 읽게 하는 일은 이 기능 범위 밖이다 |
| 버전과 기록 줄 | 사람과 에이전트는 조각만 쓴다. 버전 줄과 기록 줄은 버전 PR 만 바꾼다 |

계약은 서비스 하나(Control Plane)의 것이라 모듈 사이 import 문제는 없다. 백엔드와 웹은 계약 파일만 읽고 서로의 코드를 읽지 않는다.

## 인터페이스와 데이터

### 계약 파일

```text
contracts/
  README.md
  .redocly.yaml
  control-plane/
    openapi.yaml          # info, servers 없음, 보안 방식, 영역 파일의 paths 를 $ref 로 묶음
    common.yaml           # ErrorResponse, ErrorCode enum, 페이지 같은 공용 스키마
    chat.yaml, agent.yaml, connectors.yaml, browser.yaml, memory.yaml,
    proactive.yaml, admin.yaml, platform.yaml, internal.yaml
  changes/
    <이름>.<major|minor|patch>.md
```

- 영역 파일 이름은 `scripts/docs/feature-areas.json` 의 영역 id 를 쓴다. `/internal` 은 호출자가 Hermes 플러그인과 운영 작업이라 기능 영역과 따로 `internal.yaml` 하나에 둔다.
- OpenAPI 3.0.3 을 쓴다. 참고 저장소의 Java 생성 template 과 응답 검증기가 3.0 을 기준으로 맞춰져 있다. 3.1 은 nullable 표기가 달라 생성기마다 결과가 갈린다.
- 각 경로에 영역 tag 를 단다. 경로 목록 대조와 영역별 응답 검사가 tag 로 영역을 고른다.
- 공용 모델과 enum 은 독립 component schema 로 두고 `$ref` 로 연결한다. 2단계 Java 생성이 inline enum 과 `allOf` 상속을 받지 못한다(참고 저장소 ADR-022 의 함정).

### 오류 응답과 오류 code (스펙 DECISION7)

- `common.yaml` 의 `ErrorResponse` 가 지금 오류 본문의 모양(`code`, `message` 와 선택 칸)을 갖는다. `code` 칸은 `type: string` 이다.
- 같은 파일의 `ErrorCode` 는 오류 code 전체의 문자열 enum 이다. 응답 스키마가 이 enum 을 `$ref` 하지 않는다. 웹이 비교용 값으로만 쓴다.
- 백엔드 `ErrorCodeContractTest` 가 Java `ErrorCode` 의 이름 목록과 계약 enum 이 같은지 본다.
- 웹은 `openapi-typescript` 의 `enum: true` 를 쓰지 않고, 생성 스크립트가 `ErrorCode` enum 값을 `as const` 배열로 따로 내보낸다. 응답을 enum 으로 읽지 않으므로 새 code 가 와도 화면이 깨지지 않는다.

### SSE 와 바이너리 (스펙 DECISION15)

- SSE 경로는 응답 `text/event-stream` 에 `x-sse-event` 로 이벤트 본문 스키마를 가리킨다. 이벤트 본문은 `type` 칸을 discriminator 로 쓰는 `oneOf` 다(대화 이벤트는 지금도 `type` 칸으로 종류를 구분한다).
- 웹 생성 스크립트가 `x-sse-event` 를 읽어 경로별 이벤트 타입 별칭을 내보낸다. 응답 검사는 MockMvc 로 받은 이벤트마다 `data` 를 그 스키마로 대조한다.
- 파일 응답은 `format: binary` 로 적는다. 웹은 `Response` 를 그대로 받는다.

### 중계 경로 (스펙 DECISION14)

브라우저 중계, 플러그인 중계처럼 본문을 그대로 넘기는 `/internal` 경로는 요청과 응답을 `{}`(모든 값 허용)로 적는다. 경로와 메서드, 인증 방식만 계약이 갖는다.

### 첫 계약 추출 (PR1)

1. springdoc 이 있는 상태에서 일회성 테스트 하나가 MockMvc 로 `/v3/api-docs` 를 받아 파일로 쓴다. 이 테스트는 커밋하지 않는다.
2. 스크립트가 경로 앞부분과 컨트롤러 패키지로 영역을 정해 영역 파일로 나눈다. 패키지와 영역의 대응은 `docs/features/<영역>/` 아래 기능 README 의 `covers:` 를 따른다.
3. springdoc 이 `Object`, `Map`, `ResponseEntity<?>` 로 뽑아 모양이 비는 응답은 실제 반환 record 를 읽어 채운다. 채우지 못한 것은 `{}` 로 두고 그 영역 PR 이 채운다. PR1 본문에 남은 수를 적는다.
4. lint 를 통과시킨 뒤 springdoc 의존성을 지운다. 경로 목록 대조 테스트가 같은 PR 에서 통과해야 한다.

추출과 분리 스크립트는 한 번 쓰고 버리므로 저장소에 두지 않는다.

### 경로 목록 대조 (스펙 DECISION8, REQ5)

- `ContractPathsTest` 는 테스트 컨텍스트의 `RequestMappingHandlerMapping` 에서 (메서드, 경로 패턴) 목록을 꺼낸다. `/mcp` 와 actuator 경로는 계약 범위 밖이라 뺀다(스펙 DECISION6). 이 제외 목록은 테스트 안의 상수 하나다.
- 계약은 swagger-parser 로 진입 파일을 읽어 `$ref` 로 묶인 영역 파일까지 푼다. Gradle 안에서 Node 를 부르지 않는다.
- 경로 변수 이름은 비교하지 않고 자리만 비교한다(`/a/{id}` 와 `/a/{conversationId}` 는 같다).

### 응답 검사 (REQ3, 스펙 DECISION16)

- `backend/src/test/.../shared/contract/OpenApiResponseContract` 가 `openapi-request-validator-core` 로 MockMvc 결과를 검증한다. 참고 저장소와 같이 `mockmvc` artifact 는 쓰지 않는다(Spring 5, javax 결합).
- 계약 칸이 빠지거나 타입, nullable 이 다르면 실패다.
- 계약에 없는 칸이 응답에 더 붙은 것은 경고로만 남기고 실패시키지 않는다. 2단계 생성 record 가 알 수 없는 칸을 무시하게 만들 것이라, 칸 추가는 소비자에게 호환되는 변경으로 둔다. 영역 PR 에서 경고를 0 으로 맞춘다.
- 누락과 null 은 다르게 본다. 계약은 `required` 와 `nullable` 을 따로 적는다. 지금 응답은 Jackson 기본값으로 null 칸을 그대로 내므로, 칸이 늘 오면 `required` 에 넣고 null 일 수 있으면 `nullable: true` 를 단다. 웹 타입은 `field: T | null` 이 된다.
- `@JsonInclude(NON_NULL)` 을 단 칸은 값이 없으면 빠지므로 `required` 에 넣지 않는다. 웹 타입은 `field?: T` 가 된다.

### 웹 타입 생성 (REQ4)

- `web/scripts/generate-contracts.ts` 가 `openapi-typescript`(7.x, `immutable: true`)로 `web/src/lib/contracts/generated/control-plane.ts` 를 만들고, `ErrorCode` 배열과 SSE 이벤트 별칭을 같은 폴더에 쓴다. 이 폴더는 `.gitignore` 에 넣는다.
- `package.json` 의 `predev`, `prebuild`, `pretypecheck`, `pretest:node` 가 생성을 부른다. 브라우저 테스트와 E2E 는 `dev` 나 `build` 를 거치므로 따로 걸지 않는다.
- `callControlPlane` 에 경로 문자열로 응답 타입을 고르는 겹쳐 쓰기 시그니처를 더한다. 지금 `callControlPlane<T>` 는 영역 PR 이 옮길 때까지 남긴다. 마지막 영역 PR 이 옛 시그니처를 지운다.
- `web/Dockerfile` 의 builder 단계가 `repo` build context 에서 `contracts/` 를 복사한 뒤 생성한다. 이미 문서 복사에 쓰는 context 다.
- ky 와 클라이언트 생성은 이번 범위 밖이다(스펙 DECISION10). `fetchControlPlane` 을 바꾸지 않는다.

### 2단계: record DTO 생성 (REQ6)

- OpenAPI Generator Gradle 플러그인이 영역 파일마다 `build/generated/openapi` 에 record 를 만든다. 템플릿은 참고 저장소의 `java-record` 템플릿을 가져와 `contracts/templates/java-record/` 에 둔다.
- 패키지는 `com.bifos.assistant.<기능>.presentation.contract` 다. ADR-20261015 / package-layout 에서 presentation 이 웹 계층의 입출력(`*Dtos`)을 두는 자리이고, 생성 record 도 웹 계층의 입출력이다. `PackageLayoutRules` 에 `presentation.contract` 를 허용하는 줄을 그 PR 이 더한다.
- 기존 `*Dtos` 안의 중첩 record 와 이름이 같아도 패키지가 달라 충돌하지 않는다. 영역 PR 이 컨트롤러 반환 타입을 생성 record 로 바꾸고 옛 중첩 record 를 지운다.
- 3단계(컨트롤러 인터페이스 생성)는 2단계를 마친 뒤 따로 정한다. 지금 설계하지 않는다.

### 버전과 변경 기록 (스펙 DECISION9, DECISION17, REQ7)

- 진입 파일 `info.version` 은 1.0.0 에서 시작한다. `info.description` 맨 위에 `X.Y.Z 은 …` 기록 줄을 새것이 위로 쌓는다.
- PR 은 `contracts/changes/<이름>.<등급>.md` 를 더한다. 이름은 브랜치 이름에서 `jon890/` 을 뺀 슬러그다. 본문은 기록 줄 문장이다.
- `scripts/contracts/changes.ts check --base origin/main` 이 아래를 본다. CI 의 `quality` 잡에서 돌린다. 필수 검사 목록을 늘리지 않으려고 새 잡을 만들지 않는다.
  - `contracts/control-plane/` 을 바꿨으면 새 조각이 있다. 새 조각이 있으면 계약을 바꿨다.
  - `info.version` 과 기록 줄이 base 와 같다. 단, 버전 PR(브랜치 `contract-version`)은 이 검사 대신 조각을 모두 적용했는지 본다.
  - 조각 이름과 등급 형식.
- `scripts/contracts/changes.ts apply` 가 조각을 main 에 들어온 순서(조각을 더한 커밋의 순서)로 읽어 등급마다 버전을 올리고 기록 줄을 더한 뒤 조각을 지운다.
- `.github/workflows/contract-version.yml` 은 main push 에서 `contracts/changes/**` 가 바뀌었을 때 돈다.
  - `actions/create-github-app-token` 으로 App 토큰을 받는다. 기본 `GITHUB_TOKEN` 이 연 PR 과 push 에는 CI 가 돌지 않아 필수 검사가 채워지지 않기 때문이다.
  - 브랜치 `contract-version` 을 main 에서 새로 만들어 `apply` 결과를 커밋하고 push 한다. 이 브랜치는 봇만 쓰므로 매번 main 에서 다시 만든다. 열린 버전 PR 이 있으면 그 PR 의 브랜치를 갈아 끼우고, 없으면 새로 연다.
  - `concurrency` 그룹 하나로 직렬화한다. 버전 PR 이 머지되기 전에 계약 PR 이 더 들어오면 같은 버전 PR 에 모인다.
- 버전 PR 은 다른 PR 처럼 머지 큐가 머지한다. 사람 확인이 필요 없는 PR 이라 PR 본문에 "같은 세션 검증: 해당 없음, 버전 봇" 을 적는다.

## 실패와 일관성

- **PR1 크기**: 첫 계약은 경로 약 300개라 운영 코드 상한(`scripts/pr/pr-size.mjs`)을 넘는다. 계약을 나눠 넣으면 경로 목록 대조가 처음부터 전체를 볼 수 없다. 코디네이터가 PR1 에 `규모:예외` 라벨을 붙인다. 그 뒤 계약 변경은 운영 코드로 센다. API 변경이므로 크기도 API 변경의 크기다.
- **영역 PR 끼리 충돌**: 영역 파일이 나뉘어 있어 다른 영역 PR 은 같은 파일을 고치지 않는다. 공용 `common.yaml` 의 `ErrorCode` 는 줄 하나씩 더하므로 충돌해도 풀기 쉽다.
- **버전 PR 과 배포**: 버전 PR 머지는 `contracts/` 를 바꾸므로 이미지 게시와 배포가 한 번 더 돈다. 계약 PR 이 여럿 몰리면 버전 PR 하나에 모여 한 번만 더 돈다. 이미지 내용은 웹 생성 타입의 설명 주석만 달라진다. 이 비용은 사용자가 받아들였다(스펙 DECISION9).
- **버전 PR 이 낡음**: 버전 PR 이 열린 동안 다른 계약 PR 이 들어오면 workflow 가 브랜치를 main 에서 다시 만든다. 그래서 버전 PR 은 늘 main 의 남은 조각 전부를 담는다.
- **App 토큰이 없을 때**: workflow 는 실패로 끝나고 조각은 main 에 남는다. 조각이 남아 있어도 계약 PR 검사와 배포는 막히지 않는다. 토큰을 넣은 뒤 workflow 를 다시 돌리면 남은 조각을 한 번에 적용한다.
- **배포 순서**: 백엔드와 웹은 같은 커밋에서 함께 배포된다. 계약이 바뀐 PR 은 백엔드 응답과 웹 타입을 같은 PR 에서 맞춘다. `/internal` 을 바꾸면 Hermes 플러그인도 같은 PR 에서 맞춘다.

## 검증 전략

| 요구 | 어디서 확인하나 |
| --- | --- |
| REQ1 | CI `quality` 잡의 Redocly lint. `ContractPathsTest` 가 범위 안 경로가 모두 계약에 있음을 본다 |
| REQ2 | PR1 의 백엔드 테스트가 로그인한 사용자로 `/v3/api-docs` 와 `/swagger-ui/index.html` 에 404 를 받는다. 배포 뒤 코디네이터가 같은 경로를 확인한다 |
| REQ3 | 영역 PR 마다 응답 검사를 붙인 테스트. `OpenApiResponseContractTest` 가 칸을 지우거나 타입을 바꾼 응답이 실패하는지 본다 |
| REQ4 | 웹 `typecheck`. 영역 PR 이 그 영역 호출에 `unknown` 이 남지 않았음을 grep 검사로 보인다. 마지막 영역 PR 이 `callControlPlane<` 옛 시그니처를 지운다 |
| REQ5 | `ContractPathsTest`. 계약에 없는 경로를 더한 컨트롤러로 실패하는지 같은 테스트 파일이 본다 |
| REQ6 | 2단계 영역 PR 의 컴파일과 응답 검사 |
| REQ7 | `scripts/contracts/changes.ts` 의 Node 테스트(조각 누락, 직접 버전 수정, 적용 순서). workflow 는 버전 봇 PR 머지 뒤 첫 계약 PR 로 확인한다 |

CI 경로 판정(`scripts/ci/ci-paths.mjs`)에 `contracts/**` 를 backend, web, quality 잡으로 넣는다. `contracts/changes/**` 만 바뀐 버전 PR 도 같은 잡이 돈다.

## 사람 할 일

봇 PR 에 CI 가 돌려면 사람이 GitHub 쪽 설정을 해야 한다. 코디네이터가 사용자에게 맡긴다.

1. GitHub App 을 만들어 이 저장소에만 설치한다. 권한은 contents 쓰기, pull requests 쓰기만 준다.
2. 저장소 secret 에 App ID 와 private key 를 넣는다. 이름은 `CONTRACT_BOT_APP_ID`, `CONTRACT_BOT_PRIVATE_KEY` 다.
3. 버전 봇 PR 이 머지되기 전에 1과 2를 마친다. 마치지 못해도 "실패와 일관성" 의 "App 토큰이 없을 때" 처럼 조각이 남을 뿐이다.

## PR 나누기

스펙 DECISION11 의 순서에 버전 봇 자리를 더한다.

| PR | 담는 것 |
| --- | --- |
| PR1 | 전체 계약, `contracts/README.md`, Redocly lint, springdoc 제거, `ContractPathsTest`, `ErrorCodeContractTest`, CI 경로 판정, 조각 검사(`changes.ts check`). 첫 계약은 1.0.0 이고 조각이 필요 없다. `규모:예외` 필요 |
| PR2 | 버전 봇(`changes.ts apply`, `contract-version.yml`). 계약 변경이 시작되는 PR3 보다 먼저 들어가야 조각이 쌓이지 않는다 |
| PR3 | `OpenApiResponseContract`, 웹 생성 스크립트와 빌드 연결, Dockerfile. 경로가 적은 기억 영역에 처음 적용한다 |
| PR4~ | 영역마다 하나. 응답 검사와 웹 타입을 함께 옮긴다. 응답 모양이 빈 `{}` 를 채운다 |
| 그 뒤 | 2단계 record 생성. 영역마다 하나 |

PR 나누기는 스펙이 정한 순서를 바꾸지 않는다. 스펙의 PR2(응답 검사와 웹 생성의 첫 적용)가 PR3 으로 밀리고, 그 앞에 버전 봇 PR 이 들어간다.

## 다른 문서

- 루트 `AGENTS.md` 의 "읽기 순서" 에 `contracts/README.md` 를 더한다(PR1).
- `backend/AGENTS.md`, `web/AGENTS.md` 에 API 를 바꿀 때 계약을 먼저 고친다는 줄과 README 링크를 더한다(PR1).
- `docs/code-architecture.md` 의 모듈 경계 절에 `contracts/` 를 더한다(PR1).

## 결정

| 결정 | 종류 | ADR 또는 필요 없음의 이유 | 현재 규칙의 원본 |
| --- | --- | --- | --- |
| 계약을 원본으로 두고 서버 문서를 없앰, 버전 봇 PR | architecture | [ADR-20261204 / api-contracts](../../../adr/ADR-20261204-api-contracts.md) | `contracts/README.md`(PR1) |

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 버전 봇의 자리 | 머지 뒤 GitHub App 토큰으로 버전 PR 을 열고, 머지 큐가 머지한다 | 사용자 2026-12-04 | main 은 PR 없이 push 할 수 없고 관리자에게도 같은 규칙이 걸린다. 기본 토큰이 연 PR 에는 CI 가 돌지 않는다 |
| DECISION2 | OpenAPI 버전 | 3.0.3 | 작성자 | 2단계 Java 템플릿과 응답 검증기가 3.0 기준이다 |
| DECISION3 | 경로 목록 대조의 계약 읽기 | swagger-parser 로 진입 파일을 직접 읽는다 | 작성자 | Gradle 테스트가 Node 묶기 단계에 기대지 않는다 |
| DECISION4 | 응답에 계약 밖 칸이 더 붙은 경우 | 경고로 남기고 실패시키지 않는다 | 작성자 | 칸 추가는 소비자에게 호환되는 변경으로 둔다(스펙 DECISION16 이 설계에 맡김) |
| DECISION5 | 누락과 null | 다르게 본다. 늘 오는 칸은 `required`, null 일 수 있으면 `nullable`, `NON_NULL` 칸은 `required` 밖 | 작성자 | 지금 응답은 기본으로 null 칸을 내고, 일부 칸만 `@JsonInclude(NON_NULL)` 로 뺀다 |
| DECISION6 | 조각 검사의 자리 | 기존 필수 잡 `quality` 안 | 작성자 | 필수 검사 목록과 브랜치 보호를 바꾸지 않는다 |
| DECISION7 | 버전 봇을 넣는 PR | PR1 뒤, 응답 검사 첫 적용 앞의 독립 PR | 작성자 | 조각을 만드는 첫 계약 변경 전에 봇이 있어야 하고, PR1 은 이미 크다 |
| DECISION8 | 2단계 생성 패키지 | `<기능>.presentation.contract` | 작성자 | 생성 record 는 웹 계층의 입출력이다. 패키지가 달라 기존 `*Dtos` 와 이름이 부딪히지 않는다 |
| DECISION9 | PR1 의 크기 | 코디네이터가 `규모:예외` 를 붙인다 | 작성자 | 계약을 나눠 넣으면 경로 목록 대조가 처음부터 전체를 보지 못한다 |
| DECISION10 | 첫 적용 영역 | 기억 영역 | 작성자 | 기능 수가 가장 적고 SSE 가 없어 도구 연결만 확인하기 좋다 |
