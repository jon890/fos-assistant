# Control Plane API 계약 기술 설계

스펙: [`spec.md`](spec.md). 장기 결정은 [ADR-20261204 / api-contracts](../../../adr/ADR-20261204-api-contracts.md) 가 갖는다.

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | 저장소 최상위 `contracts/control-plane/` 에 진입 파일 `openapi.yaml` 과 영역 폴더의 도메인 파일을 둔다. 첫 계약은 PR1 에서 springdoc 이 낸 문서를 한 번 받아 영역별로 나누고 다듬는다. Redocly CLI lint 가 경고 하나도 실패로 본다 |
| REQ2 | PR1 이 springdoc 의존성과 그 버전 줄을 지운다. 문서 경로는 보안 설정에서 따로 열지 않았으므로 의존성만 지우면 로그인한 요청은 404 를 받고, 로그인하지 않은 요청은 지금처럼 인증 단계에서 거절된다 |
| REQ3 | 백엔드 테스트 도구 `OpenApiResponseContract` 가 MockMvc 응답을 계약의 그 경로, 메서드, 상태 코드 스키마와 대조한다. 영역 PR 이 그 영역의 컨트롤러 테스트에 붙인다 |
| REQ4 | 웹 `pnpm contracts` 가 `openapi-typescript` 로 진입 파일에서 타입을 만든다. 서버 쪽 호출은 경로 틀로 응답 타입을 고르는 새 호출 함수를 쓰고, 중계된 응답을 읽는 브라우저 코드는 생성된 스키마 타입을 쓴다. 영역 PR 이 그 영역의 `unknown` 과 직접 쓴 응답 타입을 바꾼다 |
| REQ5 | 백엔드 테스트 `ContractPathsTest` 가 Spring 의 요청 매핑 목록과 계약의 경로, 메서드 목록이 같은지 본다. PR1 에 넣는다 |
| REQ6 | 모든 영역의 1단계가 끝난 뒤 OpenAPI Generator Gradle 플러그인이 영역 폴더마다 record 를 만든다. 패키지와 이름은 "인터페이스와 데이터" 의 2단계 절이 정한다 |
| REQ7 | PR 은 `contracts/changes/<이름>.<등급>.md` 조각을 더한다. CI 의 `quality` 잡이 조각 누락과 버전 직접 수정을 막는다. main 에 조각이 들어오면 `version-contract` workflow 가 GitHub App 토큰으로 버전 PR 을 열거나 고친다 |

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
  .redocly.lint-ignore.yaml
  control-plane/
    openapi.yaml          # info, servers 없음(no-empty-servers 만 끔), 보안 방식, 도메인 파일의 paths 를 $ref 로 묶음
    common/<도메인>.yaml   # 둘 이상의 영역이 쓰는 스키마. ErrorResponse 와 ErrorCode enum 은 error.yaml
    <영역>/
      <도메인>.yaml        # 도메인의 경로와 그 도메인만 쓰는 스키마
      common.yaml         # 이 영역의 여러 도메인이 쓰는 스키마
      README.md           # 이 영역만의 응답 검사
  templates/
  changes/
    <이름>.<major|minor|patch>.md
```

- 영역 폴더 이름은 `scripts/docs/feature-areas.json` 의 영역 id 를 쓴다. `/internal` 은 호출자가 Hermes 플러그인과 운영 작업이라 기능 영역과 따로 `internal/` 에 둔다.
- 영역 파일 하나가 수천 줄로 길어져 도메인마다 파일을 나눴다(DECISION13). 도메인 이름은 백엔드 패키지와 `docs/features/<영역>/` 의 기능 이름에 맞춘다. 경로와 스키마를 따로 모으지 않아, API 하나를 고칠 때 대개 파일 하나만 연다.
- 도메인 파일은 자기 파일과 자기 영역의 `common.yaml`, 공용 폴더 `common/` 만 `$ref` 로 가리킨다. 함께 쓰는 스키마가 가리키는 스키마도 `common` 에 있어야 한다. `test/repo/contract-files.test.ts` 가 파일 자리와 이 규칙을 본다. 새 경로와 스키마의 자리를 고르는 법은 `contracts/README.md` 가 갖는다.
- 폴더를 나눠도 도구는 진입 파일 하나를 묶어 읽으므로 웹 타입과 응답 검사는 파일 자리를 모른다. Java 생성만 영역 폴더를 직접 읽는다(아래 2단계).
- OpenAPI 3.0.3 을 쓴다. 참고 저장소의 Java 생성 template 과 응답 검증기가 3.0 을 기준으로 맞춰져 있다. 3.1 은 nullable 표기가 달라 생성기마다 결과가 갈린다.
- lint 는 Redocly 의 recommended 규칙에 경고도 실패로 본다. 진입 파일은 서버 주소를 적지 않으므로(공개 저장소에 운영 주소를 두지 않는다) `.redocly.yaml` 에서 `no-empty-servers` 하나만 끄고 까닭을 주석으로 남긴다. 응답이 `$ref` 하지 않는 `ErrorCode` 와 `x-sse-events` 로만 가리키는 SSE 이벤트 스키마는 `no-unused-components` 경고가 나므로, 그 스키마 이름만 `.redocly.lint-ignore.yaml` 에 까닭과 함께 둔다. 규칙 자체는 끄지 않는다.
- 각 경로에 영역 tag 를 단다. 경로 목록 대조와 영역별 응답 검사가 tag 로 영역을 고른다.
- 공용 모델과 enum 은 독립 component schema 로 두고 `$ref` 로 연결한다. 2단계 Java 생성이 inline enum 과 `allOf` 상속을 받지 못한다(참고 저장소 ADR-022 의 함정).

### 도구를 두는 곳

- 저장소 루트에는 `package.json` 이 없다. Redocly CLI 와 `openapi-typescript` 는 `web/package.json` 의 devDependencies 에 버전을 고정해 넣고, `pnpm --dir web contracts:lint` 와 `pnpm --dir web contracts` 로 부른다. CI 의 `quality` 잡은 이미 web 의존성을 설치한다.
- 조각 검사 `scripts/contracts/changes.ts` 와 그 테스트는 의존성 없는 Node 로 돈다. CI 의 `quality` 잡이 문서만 바꾼 PR 에서는 의존성을 설치하지 않고 이 검사를 돌리기 때문이다. 진입 파일의 `info.version` 줄과 기록 줄은 이 스크립트가 줄 단위로 읽고 쓸 수 있는 고정된 모양으로 둔다.

### 오류 응답과 오류 code (스펙 DECISION7)

- `common/error.yaml` 의 `ErrorResponse` 가 지금 오류 본문의 모양(`code`, `message` 와 선택 칸)을 갖는다. `code` 칸은 `type: string` 이다.
- 같은 파일의 `ErrorCode` 는 오류 code 전체의 문자열 enum 이다. 응답 스키마가 이 enum 을 `$ref` 하지 않는다. 웹이 비교용 값으로만 쓴다.
- 백엔드 `ErrorCodeContractTest` 가 Java `ErrorCode` 의 이름 목록과 계약 enum 이 같은지 본다.
- 웹은 `openapi-typescript` 의 `enum: true` 를 쓰지 않고, 생성 스크립트가 `ErrorCode` enum 값을 `as const` 배열로 따로 내보낸다. 응답을 enum 으로 읽지 않으므로 새 code 가 와도 화면이 깨지지 않는다.

### SSE 와 바이너리 (스펙 DECISION15)

- SSE 스트림은 종류를 가리는 방식이 둘이다. 대화 스트림과 알림 스트림은 이름 없는 이벤트의 본문 `type` 칸으로(`body-type`), 브라우저 화면 스트림은 SSE 의 `event:` 이름(`frame`, `screen` 등)으로 종류를 나누고 본문에는 종류 칸이 없다.
- 그래서 SSE 경로의 `text/event-stream` 응답에 `x-sse-events` 를 단다. 값은 `by`(`body-type` 이나 `event-name`)와 `schemas`(종류 이름에서 스키마 `$ref` 로 가는 표)다. `body-type` 이면 본문의 `type` 값이, `event-name` 이면 `event:` 이름이 표의 키다.
- 웹 생성 스크립트가 `x-sse-events` 를 읽어 경로별 이벤트 타입(종류 이름과 본문의 쌍)을 내보낸다. 응답 검사는 MockMvc 로 받은 이벤트마다 `event:` 이름과 `data` 를 함께 읽어 표에서 스키마를 고르고 대조한다. 표에 없는 종류는 실패다. 본문 없는 연결 유지 주석(`: ping`)은 이벤트가 아니므로 건너뛴다.
- 도구 테스트에 두 방식의 예시 스트림(본문 `type` 하나, `event:` 이름 하나)을 넣어, 이름과 본문을 함께 보는지 확인한다.
- 빈 줄로 닫히지 않은 이벤트와 `event:` 이름만 있고 `data:` 가 없는 이벤트는 응답 검사에서 실패한다.
- 파일 응답은 `format: binary` 로 적는다. 웹은 `Response` 를 그대로 받는다.

### 중계 경로 (스펙 DECISION14)

브라우저 중계, 플러그인 중계처럼 본문을 그대로 넘기는 `/internal` 경로는 요청과 응답을 `{}`(모든 값 허용)로 적는다. 경로와 메서드, 인증 방식만 계약이 갖는다.

### 첫 계약 추출 (PR1)

1. springdoc 이 있는 상태에서 일회성 테스트 하나가 MockMvc 로 `/v3/api-docs` 를 받아 파일로 쓴다. 이 테스트는 커밋하지 않는다.
2. 스크립트가 경로로 영역을 정해 나눈다(그때는 영역마다 파일 하나였다). 기능 README 의 `covers:` 는 문서 영향 목록이라 한 경로가 여러 영역에 걸리거나 어디에도 없을 수 있어 쓰지 않는다. 규칙은 아래 순서이고 `contracts/README.md` 에 같은 표를 둔다.
   - `/internal/` 로 시작하면 무조건 `internal` 이다.
   - `/api/v1/admin/` 으로 시작하면 `admin` 이다.
   - 나머지는 경로 접두를 영역으로 대응한 표로 정하고, 맞는 접두가 여럿이면 가장 긴 것을 고른다. 첫 조각이 같아도 영역이 다를 수 있어서다. 접두는 문자열이 아니라 경로 조각 단위로 비교하고, 경로 변수는 이름을 보지 않고 자리만 본다(`{id}` 와 `{conversationId}` 는 같은 자리다). 경로 목록 대조와 같은 규칙이다.
     - `/api/v1/agents/{code}/proactive-check`, `/api/v1/agents/{code}/event-watches` 는 먼저 살펴보기 영역이고, 나머지 `/api/v1/agents` 는 에이전트 영역이다.
     - `/api/v1/chat/conversations/{id}/memory-uses` 는 기억 영역이고, 나머지 `/api/v1/chat` 은 대화 영역이다.
   - 표에 맞는 접두가 없으면 스크립트가 실패한다. 새 접두를 쓰는 PR 은 표에 한 줄을 더한다. 영역 이전 때 어느 파일을 고칠지는 이 표로 정해진다.
3. springdoc 이 `Object`, `Map`, `ResponseEntity<?>` 로 뽑아 모양이 비는 응답은 실제 반환 record 를 읽어 채운다. 채우지 못한 것은 `{}` 로 두고 그 영역 PR 이 채운다. PR1 본문에 남은 수를 적는다.
4. lint 를 통과시킨 뒤 springdoc 의존성을 지운다. 경로 목록 대조 테스트가 같은 PR 에서 통과해야 한다.

추출과 분리 스크립트는 한 번 쓰고 버리므로 저장소에 두지 않는다.

### 경로 목록 대조 (스펙 DECISION8, REQ5)

- `ContractPathsTest` 는 기존 전체 컨텍스트 테스트 기반([ADR-20261007 / test-context-base](../../../../backend/docs/adr/ADR-20261007-test-context-base.md))에서 `RequestMappingHandlerMapping` 의 (메서드, 경로 패턴) 목록을 꺼낸다. 그중 `/api/v1/` 과 `/internal/` 로 시작하는 것만 남긴다(스펙 DECISION6). 그래서 `/mcp` 와 Spring Boot 의 `/error` 는 따로 빼지 않아도 제외된다.
- 계약은 swagger-parser 로 진입 파일을 읽어 `$ref` 로 묶인 도메인 파일까지 푼다. Gradle 안에서 Node 를 부르지 않는다.
- 경로 변수 이름은 비교하지 않고 자리만 비교한다(`/a/{id}` 와 `/a/{conversationId}` 는 같다).
- 여러 조각을 받는 경로 변수(`/api/v1/workspace/files/{*path}`)는 OpenAPI 로 그대로 쓸 수 없다. 계약에는 `/api/v1/workspace/files/{path}` 로 적고 그 매개변수에 `x-multi-segment: true` 를 단다. 테스트는 `{*x}` 를 여러 조각 자리로, 일반 `{x}` 와 다른 자리로 본다. 그래서 한쪽에만 `x-multi-segment` 가 있으면 실패한다.
- 메서드를 적지 않은 매핑은 실패로 본다. 계약은 메서드마다 연산을 적어야 하기 때문이다. 예외는 테스트 안의 허용 목록(매핑 위치와 까닭)에만 둔다. 지금 허용할 것은 브라우저 중계 컨트롤러의 `/internal/browser-gateway/{token}/**` 모든 메서드 처리 하나다. 화면에서 온 요청이면 403, 아니면 404 를 내는 실패 전용 응답이라 외부가 기대고 부르는 연산이 아니고, 계약에 연산으로 적지 않는다.
- WebSocket 경로는 MVC 매핑 목록에 없다. 스펙 DECISION6 이 `/internal` 전부를 넣기로 했으므로 계약에 적는다. 처리기 등록은 `/internal/browser-gateway/**` 전체를 받지만 연결에 성공하는 주소는 handshake 판정이 정한 `/internal/browser-gateway/{token}/devtools/{kind}/{id}`(`kind` 는 `page`, `browser`)뿐이고 나머지는 404 다. 그래서 계약에는 이 좁은 주소를 `GET` 연산으로 적는다. `kind` 는 enum, `id` 는 handshake 판정과 같은 형식(영문, 숫자, 하이픈 1~128자)의 pattern, 연산에는 `x-websocket: true` 를 단다.
- 응답은 101(연결 전환)과, 연결을 거절할 때 handshake 가 내는 빈 본문 상태를 모두 적는다. 화면에서 온 요청(`Origin` 이 있음)은 403, 주소나 접근 표식이 맞지 않으면 404, 연결 전환 머리 형식이 틀리면 400 이고, 중계 판정의 실패는 브라우저 상태와 HTTP 상태의 대응표가 정한 409, 502, 503 이다. 지원하지 않는 WebSocket 버전은 Spring 의 기본 handshake 가 426 과 `Sec-WebSocket-Version` 머리로 거절하고, 이 연산의 응답에 둘 다 적는다. 400 은 Spring 이 설명 본문을 붙일 수 있다.
- 사람이 브라우저를 쓰는 중이면 handshake 는 거절하지 않고 그 경우를 대응표에 넘기기 전에 따로 처리해 연결을 연다. 연결은 101 로 열린 뒤 WebSocket 처리기가 Chrome 에 붙기 전에 종료 코드 4423 으로 닫힌다. 대응표의 HTTP 423 은 일반 HTTP 중계에서만 나오므로 이 연산의 거절 응답에 넣지 않는다. 계약에는 101 응답의 설명과 `x-websocket-close-codes` 에 4423 과 그 뜻을 적는다.
- 테스트는 계약의 거절 상태 목록이, handshake 의 거절 상태와 대응표가 낼 수 있는 상태에서 handshake 가 먼저 처리하는 사람 사용 중(423)을 뺀 목록과 같은지 본다. 사람 사용 중에는 101 로 열린 뒤 4423 으로 닫히는지도 본다. 이미 403 을 확인하는 WebSocket 통합 테스트도 이 연산의 계약에 연결한다.
- 원본은 handshake 판정이다. 테스트는 계약의 `x-websocket` 연산 경로가 handshake 판정의 경로 규칙과 같은지 보고(판정 클래스의 경로 규칙을 테스트가 읽을 수 있게 둔다), 허용 주소는 handshake 를 통과하고 같은 등록 아래 다른 주소(`kind` 가 다른 것, 조각이 더 많은 것)는 404 인지 확인한다. 그 연산 경로가 WebSocket 처리기 등록 아래에 있는지도 본다.
- 101 만 있는 연산은 Redocly recommended 의 `operation-2xx-response` 경고가 난다. 이 연산 하나만 `.redocly.lint-ignore.yaml` 에 까닭(WebSocket 연결 전환은 2xx 가 없다)과 함께 두고, 같은 lint 설정으로 CI 에서 확인한다.
- 테스트는 두 방향을 다 본다. 코드에만 있는 경로와 계약에만 있는 경로를 각각 실패로 낸다. 도구 테스트에 경로를 더한 경우, 지운 경우, 여러 조각 경로, 메서드 없는 매핑, WebSocket 경로를 예시로 넣는다.

### 응답 검사 (REQ3, 스펙 DECISION16)

- `backend/src/test/.../shared/contract/OpenApiResponseContract` 가 `openapi-request-validator-core` 로 MockMvc 결과를 검증한다. 참고 저장소와 같이 `mockmvc` artifact 는 쓰지 않는다(Spring 5, javax 결합).
- 계약 칸이 빠지거나 타입, nullable 이 다르면 실패다.
- 계약에 없는 칸이 응답에 더 붙은 것은 경고로만 남기고 실패시키지 않는다. 2단계 생성 record 가 알 수 없는 칸을 무시하게 만들 것이라, 칸 추가는 소비자에게 호환되는 변경으로 둔다. 영역 PR 에서 경고를 0 으로 맞춘다.
- 누락과 null 은 다르게 본다. 계약은 `required` 와 `nullable` 을 따로 적는다. 지금 응답은 Jackson 기본값으로 null 칸을 그대로 내므로, 칸이 늘 오면 `required` 에 넣고 null 일 수 있으면 `nullable: true` 를 단다. 웹 타입은 `field: T | null` 이 된다.
- `@JsonInclude(NON_NULL)` 을 단 칸은 값이 없으면 빠지므로 `required` 에 넣지 않는다. 웹 타입은 `field?: T` 가 된다.

### 웹 타입 생성 (REQ4)

- `web/scripts/generate-contracts.mts` 가 `openapi-typescript`(7.x, `immutable: true`)로 공용 웹 패키지의 `web/packages/shared/build/contracts/control-plane.ts` 에 타입을 한 번 만든다. 같은 실행에서 `web/src/lib/contracts/generated/` 에 공용 타입을 다시 내보내는 파일과 `ErrorCode` 배열, SSE 이벤트 별칭을 쓴다. 생성 폴더는 `.gitignore` 에 넣는다.
- `package.json` 의 `predev`, `prebuild`, `pretypecheck`, `pretest:node`, `pretest:browser`, `pretest:browser:pure` 가 `pnpm generate` 로 생성을 부른다. 이 명령은 테마 팩의 CSS 도 함께 만든다. 브라우저 테스트는 생성 파일을 직접 읽는데 CI 의 shard 는 웹 빌드를 캐시에서 받아 `build` 를 건너뛸 수 있어 따로 건다. E2E 는 `dev` 나 `build` 를 거치므로 걸지 않는다.
- 지금 `callControlPlane(path)` 는 `/api/v1/x/${id}` 처럼 값이 채워진 문자열을 받아 그 문자열로는 계약의 경로 키를 고를 수 없다. 그래서 `web/src/lib/control-plane.ts` 에 새 함수 `callContract(method, template, { params, query, body })` 를 더한다. `template` 은 계약의 경로 키(`/api/v1/x/{id}`)이고 함수가 `params` 로 주소를 채운다. 응답 타입은 `paths[template][method]` 의 2xx 응답 본문이다. 결과는 지금처럼 `ControlPlaneResult` 로 돌려준다.
- `requestControlPlane` 과 `forwardControlPlane` 으로 응답을 그대로 넘기는 Next 경로는 서버 쪽에서 본문을 읽지 않는다. 그 응답을 읽는 브라우저 코드가 직접 쓴 타입 대신 생성된 `components["schemas"]` 타입을 쓴다. 영역 PR 이 그 영역의 브라우저 쪽 타입도 함께 바꾼다.
- 라우트는 `callContract` 를 쓴다. `callControlPlane` 은 그 함수가 응답 본문을 읽는 구현으로 `web/src/lib/control-plane.ts` 안에만 남는다.
- 생성 스크립트는 계약 폴더를 환경 변수 `CONTRACTS_DIR` 로 받고 기본값은 `../contracts` 다. `web/Dockerfile` 의 builder 단계(WORKDIR `/app`)가 `repo` build context 에서 `contracts/` 를 `/contracts` 로 복사하므로 기본값이 그대로 맞는다. `repo` context 는 지금 runner 단계의 문서 복사에만 쓰지만 같은 빌드에 이미 주어져 있다.
- ky 와 클라이언트 생성은 이번 범위 밖이다(스펙 DECISION10). `fetchControlPlane` 을 바꾸지 않는다.

### 2단계: record DTO 생성 (REQ6)

| 영역 | 생성하는 응답 | 남은 범위 |
| --- | --- | --- |
| 기억 | 기억 영역의 응답 | |
| 플러그인 연결과 공통 | 연결, 목록, OAuth, 허락, 승인과 상품 제안 응답. 오류 응답과 원고, 금융, 결제 카드 공통 모델. 끝난 일과 실행 트리가 함께 쓰는 첨부 응답 | |
| 할 일 | 할 일과 확인 카드, 대화별 할 일 응답 | |
| 에이전트와 관리자 | 도구 묶음과 그 항목 응답 | |
| 끝난 일 | 첨부를 담는 끝난 일 응답 | |
| 실행 트리 | 첨부를 담는 실행 트리 항목 응답 | |

2단계로 옮기기로 한 응답은 모두 생성 record 다. 남은 범위 칸은 비어 있다.

- OpenAPI Generator Gradle 플러그인이 영역 폴더마다 `build/generated/openapi` 에 record 를 만든다. 템플릿은 `contracts/templates/java-record/` 에 둔다. 참고 저장소의 `java-record` 템플릿과 같은 방식이고, 지금 계약이 쓰는 record 와 enum 부분만 이 저장소에서 새로 썼다. 참고 저장소는 공개 저장소가 아니라 원문을 옮기지 않았고, 그 템플릿의 `oneOf` 부모는 해당 스키마를 가진 영역을 옮길 때 더한다. 상품 제안 응답의 `snapshot`과 `choice`는 임의의 JSON 값이므로 `schemaMappings`로 Jackson의 `JsonNode`에 연결한다.
- 만드는 것은 응답 record 와 enum 이다. 이름이 `Request` 로 끝나는 스키마는 만들지 않는다. REQ6 이 응답 DTO 를 대상으로 하고 생성 record 에는 검증 annotation 이 없기 때문이다. 요청 record 는 Bean Validation 을 달아 직접 쓰고, 요청 칸의 값이 계약 enum 이면 생성 enum 을 그 칸의 타입으로 쓴다.
- 패키지는 `com.bifos.assistant.shared.contract.<영역 폴더 이름>` 이다. 도메인은 패키지에 넣지 않는다. 계약 영역(`connectors`, `platform`, `internal` 등)은 Java 기능 패키지(`connector`, `usage` 등)와 1:1 로 맞지 않고, admin 아래에는 정해진 패키지만 둘 수 있다(rule-79). `shared` 는 층 순서 밖이라 어느 기능이든 쓸 수 있고, 생성 record 는 다른 패키지를 쓰지 않으므로 `shared` 가 도메인 패키지를 쓰지 않는다는 규칙도 지킨다([ADR-20261202 / package-layer-direction](../../../../backend/docs/adr/ADR-20261202-package-layer-direction.md)).
- 최상위 클래스의 단순 이름은 운영 코드 전체에서 하나여야 한다(rule-45). `*Dtos` 안의 중첩 record 는 이 규칙에 들지 않는다. 같은 이름의 최상위 클래스(`shared.error.ErrorResponse`, `application.dto` 의 record 등)가 같은 응답이면 그 영역 PR 이 직접 쓴 클래스를 지우고 생성 record 로 바꾼다. 다른 뜻의 클래스면 계약의 스키마 이름에 `View` 를 붙여 피한다. 겹침은 rule-45 테스트가 잡는다.
- 칸 안에 바로 적은 enum 은 템플릿이 타입을 만들지 않는다. 옮기는 영역 PR 이 독립 스키마로 뺀다.
- 응답을 채우는 코드(엔티티에서 칸을 고르는 정적 메서드)는 그 기능의 presentation 에 직접 쓴다. `GeneratedResponseTypesTest` 가 옮긴 영역의 컨트롤러가 생성 타입만 돌려주는지 본다.
- 백엔드 이미지는 웹과 같은 방식으로 `repo` build context 를 받아 builder 단계가 `contracts/` 를 `/contracts` 로 복사하고, Gradle 생성 작업이 `../contracts` 를 읽는다(`backend/Dockerfile`, `publish-images.yml`). PR CI 에는 백엔드 이미지를 빌드하는 job 이 없다. 이미지 빌드를 바꾸는 PR 은 머지 전에 Docker 로 한 번 빌드해 확인한다.
- 생성 작업은 영역 폴더마다 하나씩 두고 출력 폴더를 `build/generated/openapi/<영역>` 으로 나눈다. 모든 생성 작업을 main source set 에 넣고 `compileJava` 가 그 작업들에 기대게 한다.
- 생성기는 파일 하나를 읽고, 그 파서는 폴더로 나뉜 파일 사이의 배열 항목 `$ref` 를 풀지 못해 `List<Object>` 를 만든다(2026-12-25 확인). 그래서 생성 작업 앞의 작업이 만들 스키마와 그것이 가리키는 같은 영역의 스키마를 `build/contract-specs/<영역>` 에 한 파일로 합치고, 공용 폴더도 그 옆에 `common.yaml` 하나로 합친다.
- 공용 폴더 `common/` 의 스키마는 `common` 작업 하나만 `shared.contract.common` 에 만들고, 다른 영역 작업은 `importMappings` 로 그 클래스를 가리켜 다시 만들지 않는다. 플러그인 연결 영역에서 쓰는 공통 타입과 오류 응답은 `common` 작업이 만든다. 오류의 선택 칸은 값이 없으면 생략하고 연결 응답의 필수 칸은 값이 없어도 남긴다.
- 계약의 `ErrorCode` enum 은 웹 비교용이라 Java 로 만들지 않는다. Java 의 `shared.error.ErrorCode` 와 단순 이름이 겹치기 때문이다.
- 계약 영역은 경로로 나뉘므로 그 영역의 컨트롤러가 다른 Java 패키지에 있을 수 있다. 기억 영역 계약의 `MemoryUseView`(이 답에 쓴 기억)는 컨트롤러가 대화 패키지에 있지만 기억 영역 PR 이 함께 옮긴다.
- 3단계(컨트롤러 인터페이스 생성)는 2단계를 마친 뒤 따로 정한다. 지금 설계하지 않는다.

### 버전과 변경 기록 (스펙 DECISION9, DECISION17, REQ7)

- 진입 파일 `info.version` 은 1.0.0 에서 시작한다. `info.description` 맨 위에 `X.Y.Z 은 …` 기록 줄을 새것이 위로 오게 넣고, `apply` 가 최근 다섯 줄(`KEPT_RECORDS`)만 남긴다. 계약을 여는 에이전트가 옛 기록까지 읽지 않게 하려는 것이다(사용자 결정 2026-12-28).
- PR 은 `contracts/changes/<이름>.<등급>.md` 를 더한다. 이름은 브랜치 이름에서 `jon890/` 을 뺀 슬러그다. 본문은 기록 줄 문장이다.
- `test/repo/doc-files.test.ts` 는 `docs/` 밖의 Markdown 을 정해진 자리만 허용한다. PR1 이 `OUTSIDE_DOCS` 에 `^contracts/changes/[a-z0-9._-]+\.(major|minor|patch)\.md$` 를 더하고, 까닭(계약 변경 조각은 버전 PR 이 읽고 지우는 입력이다)을 주석으로 남긴다. 맞는 이름과 틀린 이름(등급 없음, 하위 폴더)의 테스트도 함께 더한다. `contracts/README.md` 는 이미 README 규칙이 허용한다.
- `scripts/contracts/changes.ts check --base <SHA> --head <SHA>` 가 아래를 본다. CI 의 `quality` 잡에서 PR 이벤트일 때만 돌고, base 는 체크아웃한 merge 커밋의 첫째 부모(`HEAD^1`, CI 가 합친 main)로 고정한다. 이벤트의 `pull_request.base.sha` 는 그 뒤 main 에 들어온 커밋을 빠뜨려 그 변경을 이 PR 의 변경으로 잡을 수 있어 쓰지 않는다(2026-12-10 개정, 마이그레이션과 플러그인 버전 검사도 같은 기준을 쓴다). 필수 검사 목록을 늘리지 않으려고 새 잡을 만들지 않는다.
- 일반 PR 은 아래를 지킨다.
  - `contracts/control-plane/` 의 yaml 을 바꿨으면 새 조각이 있다. 영역 폴더의 README 는 계약이 아니라 조각이 필요 없다. 새 조각이 있으면 계약을 바꿨다.
  - 조각은 더하기만 한다. base 에 있던 조각을 지우거나 고치면 실패다.
  - 조각을 되살리는 길은 두지 않는다. 일반 PR 은 조각을 지울 수 없으므로 조각이 main 에서 사라지는 길은 버전 PR 뿐이고, 버전 PR 은 같은 base 의 `apply` 결과와 같아야 하므로 적용하지 않은 조각을 지울 수 없다. 계약 변경 없이 조각만 더하는 PR 은 늘 실패한다.
  - `info.version` 과 기록 줄이 base 와 같다.
  - 조각 이름과 등급 형식. 본문은 앞뒤 공백을 뺀 한 줄이다. 비었거나 여러 줄이면 실패다.
  - 진입 파일 `info.description` 은 `description: |` 자리를 유지한다. 이 줄이 아니면 `apply` 가 기록 줄을 넣지 못하므로 실패다.
- 버전 PR 은 아래를 지킨다. 버전 PR 인지는 head 브랜치가 `contract-version` 이고 PR 작성자가 저장소에 설치한 App 의 봇 계정인지로 정한다. 둘 중 하나만 맞으면 실패다. 예외로 같은 봇이 `plugin-version` 브랜치로 연 플러그인 버전 PR 은 일반 PR 규칙으로 본다(2026-12-09 개정, [`connectors/README.md`](../../../../connectors/README.md) 의 "버전과 바뀐 점"). CI 의 `quality` 잡은 작성자 로그인을 저장소 변수 `CONTRACT_BOT_LOGIN` 과 비교한다. 변수가 비어 있으면 그 브랜치는 통과하지 못한다.
  - 같은 base 에서 `apply` 를 다시 돌린 결과와 PR 의 전체 변경이 같아야 한다. 계약 본문이나 다른 파일을 함께 바꾸면 실패다.
  - CI 는 `pull_request` 이벤트가 checkout 하는 GitHub 임시 머지 결과에서 돌고, 기대 결과는 그 머지 결과의 첫째 부모(`HEAD^1`)에서 `apply` 를 돌려 만든다. 그 사이 main 에 새 조각이 들어와 기대 결과가 달라지면 실패한다. main push 로 다시 도는 workflow 가 브랜치를 새로 만들어 고친다.
  - 버전 PR 의 CI 가 통과한 뒤 다른 계약 PR 이 머지되면, 봇이 브랜치를 다시 만들기 전에 머지 큐가 이전 CI 결과로 버전 PR 을 머지할 수 있다. 이것을 막으려고 orch 머지 큐의 설정 `queue.shared_groups` 에 `contracts: "^contracts/"` 묶음을 둔다. PR 과 main 이 둘 다 `contracts/` 를 바꿨으면 이전 CI 결과를 믿지 않고 다시 합쳐 검사하게 된다. worker 는 큐 설정을 고치지 않으므로 코디네이터가 넣는다. 설정은 반영됐다(2026-12-04). 머지 판정을 저장소 스크립트에서 orch 로 옮긴 뒤(2026-12-15) 이 묶음은 orch 설정에만 있다.
- 첫 계약(PR1)은 base 에 계약이 없을 때만 조각 없이 들어올 수 있다. 이 예외도 테스트에 둔다.
- 테스트는 조각 누락, 버전 직접 수정, 기존 조각 삭제, 봇이 아닌 계정의 `contract-version` 브랜치, 버전 PR 의 계약 본문 변경, base 가 움직인 버전 PR, 첫 계약 예외를 각각 넣는다.
- `scripts/contracts/changes.ts apply` 가 조각을 main 에 들어온 순서(main 의 첫 부모 이력에서 조각을 더한 커밋의 순서)로 읽어 등급마다 버전을 올리고 기록 줄을 더한 뒤 조각을 지운다. 같은 경로를 버전 PR 이 지운 뒤 다시 더하면 그 경로의 가장 최근 추가 커밋을 쓴다.
- `.github/workflows/version-contract.yml` 은 main push 에서 `contracts/changes/**` 나 이 workflow 파일이 바뀌었을 때, 그리고 수동 실행(`workflow_dispatch`)으로 돈다. workflow 파일이 트리거에 들어 있어 PR2 머지 때도 한 번 돌고, 그 사이 쌓인 조각을 적용한다.
  - 남은 조각이 없으면 아무것도 하지 않고 끝난다. 버전 PR 머지도 조각을 지워 이 workflow 를 깨우지만, 남은 조각이 없으므로 새 PR 을 열지 않는다.
  - `actions/create-github-app-token` 으로 App 토큰을 받는다. 기본 `GITHUB_TOKEN` 으로 push 한 커밋은 다른 workflow 를 깨우지 않고, 그 토큰으로 연 PR 의 CI 는 사람이 실행을 승인할 때까지 기다릴 수 있다. 어느 쪽이든 사람 없이 필수 검사가 채워지지 않는다.
  - 브랜치 `contract-version` 을 실행 시점의 최신 main 에서 새로 만들어 `apply` 결과를 커밋하고 push 한다. 트리거된 커밋이 아니라 `git fetch origin main` 으로 받은 main 을 쓴다. 푸시 직전에 main 이 바뀌면 그 main 으로 다시 적용하고, 세 번을 넘기면 푸시하지 않고 실패한다. 이 브랜치는 봇만 쓰므로 매번 main 에서 다시 만든다.
  - 열린 버전 PR 은 이 저장소가 소유한 `contract-version` 브랜치이면서 작성자가 봇인 PR 만 갱신으로 본다. `gh pr list --head` 는 다른 저장소의 같은 이름 브랜치도 돌려주므로, 소유자와 작성자를 `scripts/contracts/version-pr.ts` 로 확인한 뒤에 없을 때만 새로 연다.
  - `concurrency` 그룹 하나로 직렬화한다. 버전 PR 이 머지되기 전에 계약 PR 이 더 들어오면 같은 버전 PR 에 모인다.
- 버전 PR 은 CI 를 통과하면 `.github/workflows/version-automerge.yml` 이 머지한다(사용자 결정 2026-12-24). 플러그인 버전 PR 도 같다. 사람 확인이 필요 없는 PR 이라 PR 본문에 "같은 세션 검증: 해당 없음, 버전 봇" 을 적는다.
  - CI workflow 가 끝난 뒤의 `workflow_run` 으로 돈다. 이 이벤트는 늘 main 의 workflow 를 쓴다. PR 의 파일은 git 객체로만 읽고 실행하지 않는다.
  - `scripts/contracts/version-automerge.ts` 가 아래를 모두 확인한다. CI 를 통과한 커밋이 지금 head 이고 Draft 가 아니다. 봇이 연 이 저장소의 PR 이고, CI 를 시작한 계정과 커밋 작성자가 봇이고, main 위에 커밋이 하나다. 바뀐 파일과 내용이 base 에서 조각을 반영한 결과와 같다. 플러그인의 `test/resources/connector-argument-catalog.json` 은 내용을 재현하지 못해 경로만 허용하고, 내용은 CI 의 hermes-python 이 본다.
  - 하나라도 틀리면 머지하지 않고 까닭을 PR 댓글 하나에 남긴다. 다시 틀리면 그 댓글을 고쳐 쓴다. 이때는 코디네이터가 머지 큐로 머지하거나 버전 workflow 를 수동 실행해 PR 을 다시 만든다.
  - base 뒤에 main 의 조각이 바뀌었으면 댓글 없이 넘어간다. 버전 workflow 가 PR 을 다시 만들고 그 CI 뒤에 다시 본다. PR 이 고친 파일을 main 이 바꿨으면 머지하지 않는다. 머지 큐의 `contracts` 묶음이 막던 낡은 CI 결과를 여기서는 이 확인이 막는다.
  - 머지는 App 토큰으로 하고 확인한 커밋을 지정한다. 필수 검사는 브랜치 보호가 막으며 관리자 권한으로 넘기지 않는다. 기본 `GITHUB_TOKEN` 으로 머지하면 main 의 CI 와 이미지 게시가 돌지 않는다.
  - GitHub 의 auto-merge 를 쓰지 않는 까닭은 [ADR-20261202 / ci-job-selection](../../../adr/ADR-20261202-ci-job-selection.md) 의 "고르지 않은 방법" 이 갖는다.

## 실패와 일관성

- **PR1 크기**: 첫 계약은 경로 약 300개라 운영 코드 경고 기준(`scripts/pr/pr-size.mjs`)을 넘을 수 있다. 계약을 나눠 넣으면 경로 목록 대조가 처음부터 전체를 볼 수 없다. 그래서 나누지 않고 크기 경고의 까닭을 PR1 본문에 적는다. 그 뒤 계약 변경은 운영 코드로 센다. API 변경이므로 크기도 API 변경의 크기다.
- **PR 끼리 충돌**: 도메인 파일이 나뉘어 있어 다른 도메인을 고치는 PR 은 진입 파일 말고는 같은 파일을 고치지 않는다. 공용 `common/error.yaml` 의 `ErrorCode` 는 줄 하나씩 더하므로 충돌해도 풀기 쉽다.
- **버전 PR 과 배포**: 버전 PR 머지는 `contracts/` 를 바꾸므로 이미지 게시와 배포가 한 번 더 돈다. 계약 PR 이 여럿 몰리면 버전 PR 하나에 모여 한 번만 더 돈다. 이미지 내용은 웹 생성 타입의 설명 주석만 달라진다. 이 비용은 사용자가 받아들였다(스펙 DECISION9). 자동으로 머지하므로 조각이 main 에 들어올 때마다 사람 손을 거치지 않고 배포가 한 번 더 이어진다.
- **버전 PR 이 낡음**: 버전 PR 이 열린 동안 다른 계약 PR 이 들어오면 workflow 가 브랜치를 main 에서 다시 만든다. 그래서 버전 PR 은 늘 main 의 남은 조각 전부를 담는다.
- **App 토큰이 없을 때**: workflow 는 실패로 끝나고 조각은 main 에 남는다. 조각이 남아 있어도 계약 PR 검사와 배포는 막히지 않는다. 토큰을 넣은 뒤 workflow 를 다시 돌리면 남은 조각을 한 번에 적용한다.
- **배포 순서**: 백엔드와 웹은 같은 커밋에서 함께 배포된다. 계약이 바뀐 PR 은 백엔드 응답과 웹 타입을 같은 PR 에서 맞춘다. `/internal` 을 바꾸면 Hermes 플러그인도 같은 PR 에서 맞춘다.

## 검증 전략

| 요구 | 어디서 확인하나 |
| --- | --- |
| REQ1 | CI `quality` 잡의 Redocly lint(필수 검사 `quality` 와 `required` 가 함께 실패한다). `ContractPathsTest` 가 범위 안 경로가 모두 계약에 있음을 본다 |
| REQ2 | PR1 의 백엔드 테스트가 로그인한 사용자로 `/v3/api-docs` 와 `/swagger-ui/index.html` 에 404 를 받는다. 로그인하지 않은 요청의 상태 코드는 단정하지 않는다. 배포 뒤 코디네이터가 같은 경로를 확인한다 |
| REQ3 | 영역 PR 마다 응답 검사를 붙인 테스트. `OpenApiResponseContractTest` 가 칸을 지우거나 타입을 바꾼 응답이 실패하는지 본다 |
| REQ4 | 웹 `typecheck`. 계약 칸 이름이 바뀌면 생성 타입과 `ContractFieldsCovered` 가 실패한다. `web/test/node/contract-call-sites.test.ts` 가 라우트의 `callControlPlane` 직접 호출을 실패로 본다 |
| REQ5 | `ContractPathsTest`. 계약에 없는 경로를 더한 컨트롤러로 실패하는지 같은 테스트 파일이 본다 |
| REQ6 | 2단계 영역 PR 의 컴파일과 응답 검사 |
| REQ7 | `scripts/contracts/changes.ts` 의 Node 테스트(조각 누락, 직접 버전 수정, 적용 순서). workflow 는 버전 봇 PR 머지 뒤 첫 계약 PR 로 확인한다 |

CI 경로 판정(`scripts/ci/select/ci-paths.mjs`)에 `contracts/**` 를 backend, web, quality 출력으로 넣는다. 계약 lint 는 `quality` 잡 안에서 `quality` 출력이 참일 때 돈다. 그래서 `contracts/**` 만 바뀐 PR 도 lint 가 돌게 하고, 그 경우를 `scripts/ci/select/ci-paths.test.ts` 에 더한다. `quality` 는 필수 검사이고, 필수 검사 `required` 의 `web` 판정도 `quality` 성공을 요구한다(`scripts/ci/run/ci-required.ts`). 버전 값과 기록 줄, 지운 조각만 바뀐 버전 PR 은 `backend` 를 건너뛰고 web 과 quality 만 돈다([ADR-20261202 / ci-job-selection](../../../adr/ADR-20261202-ci-job-selection.md#버전만-바꾼-pr)).

## 사람 할 일

봇 PR 에 CI 가 돌려면 사람이 GitHub 쪽 설정을 해야 한다. 코디네이터가 사용자에게 맡긴다.

1. GitHub App 을 만들어 이 저장소에만 설치한다. 권한은 contents 쓰기, pull requests 쓰기만 준다.
2. 저장소 secret 에 App ID 와 private key 를 넣는다. 이름은 `CONTRACT_BOT_APP_ID`, `CONTRACT_BOT_PRIVATE_KEY` 다. 버전 PR 검사가 작성자를 비교할 봇 로그인은 저장소 변수 `CONTRACT_BOT_LOGIN` 에 넣는다. 값은 앱 slug 뒤에 `[bot]` 을 붙인 이름이다.
3. 코디네이터가 머지 큐 설정 `queue.shared_groups` 에 `contracts: "^contracts/"` 묶음을 넣고(설정 반영됨, 2026-12-04), 버전 PR 과 main 이 서로 다른 계약 파일과 조각을 바꾼 경우를 큐 판정에 넣어 최신화가 필요하다고 나오는지 확인한다.
4. PR2 의 머지 필수 조건은 3(큐 설정과 큐 판정 확인)뿐이다. 낡은 CI 결과로 버전 PR 이 머지될 수 있기 때문이다.
5. 1과 2(App 과 secret)는 PR2 머지를 막지 않는다. 없으면 PR2 머지 뒤 workflow 가 실패하고 조각이 main 에 남는다. 1과 2를 마친 뒤 workflow 를 수동 실행하면 그때까지 쌓인 조각을 버전 PR 하나로 적용한다("실패와 일관성" 의 "App 토큰이 없을 때").

## PR 나누기

스펙 DECISION11 의 순서에 버전 봇 자리를 더한다.

| PR | 담는 것 |
| --- | --- |
| PR1 | 전체 계약, `contracts/README.md`, Redocly lint, springdoc 제거, `ContractPathsTest`, `ErrorCodeContractTest`, CI 경로 판정, 조각 검사(`changes.ts check`). 첫 계약은 1.0.0 이고 조각이 필요 없다. 크기 경고가 나면 본문에 까닭을 적는다 |
| PR2 | 버전 봇(`changes.ts apply`, `version-contract.yml`)과 머지 전 재검사 묶음(orch 머지 큐 설정의 `contracts`). 계약 변경이 시작되는 PR3 보다 먼저 들어가야 조각이 쌓이지 않는다 |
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
| DECISION1 | 버전 봇의 자리 | 머지 뒤 GitHub App 토큰으로 버전 PR 을 열고, 머지 큐가 머지한다. 2026-12-24 개정: CI 를 통과하면 `version-automerge` workflow 가 머지한다 | 사용자 2026-12-04, 개정 2026-12-24 | main 은 PR 없이 push 할 수 없고 관리자에게도 같은 규칙이 걸린다. 기본 토큰의 push 는 CI 를 깨우지 않고, 그 토큰이 연 PR 의 CI 는 사람 승인을 기다릴 수 있다 |
| DECISION2 | OpenAPI 버전 | 3.0.3 | 작성자 | 2단계 Java 템플릿과 응답 검증기가 3.0 기준이다 |
| DECISION3 | 경로 목록 대조의 계약 읽기 | swagger-parser 로 진입 파일을 직접 읽는다 | 작성자 | Gradle 테스트가 Node 묶기 단계에 기대지 않는다 |
| DECISION4 | 응답에 계약 밖 칸이 더 붙은 경우 | 경고로 남기고 실패시키지 않는다 | 작성자 | 칸 추가는 소비자에게 호환되는 변경으로 둔다(스펙 DECISION16 이 설계에 맡김) |
| DECISION5 | 누락과 null | 다르게 본다. 늘 오는 칸은 `required`, null 일 수 있으면 `nullable`, `NON_NULL` 칸은 `required` 밖 | 작성자 | 지금 응답은 기본으로 null 칸을 내고, 일부 칸만 `@JsonInclude(NON_NULL)` 로 뺀다 |
| DECISION6 | 조각 검사의 자리 | 필수 잡 `quality` 안. lint 도 같은 잡에 있다 | 작성자 | 필수 검사 목록과 브랜치 보호를 바꾸지 않는다. 조각 검사는 의존성이 필요 없고 lint 는 web 의존성이 필요하다 |
| DECISION7 | 버전 봇을 넣는 PR | PR1 뒤, 응답 검사 첫 적용 앞의 독립 PR | 작성자 | 조각을 만드는 첫 계약 변경 전에 봇이 있어야 하고, PR1 은 이미 크다 |
| DECISION8 | 2단계 생성 패키지 | `shared.contract.<영역 폴더 이름>`. 이름이 겹치면 직접 쓴 클래스를 지우거나 스키마에 `View` 를 붙인다 | 작성자 | 계약 영역과 Java 기능이 1:1 이 아니고 admin 패키지 모양이 정해져 있다(rule-79). 단순 이름은 전체에서 하나여야 한다(rule-45) |
| DECISION9 | PR1 의 크기 | 나누지 않고, 크기 경고가 나면 PR 본문에 까닭을 적는다 | 작성자 | 계약을 나눠 넣으면 경로 목록 대조가 처음부터 전체를 보지 못한다 |
| DECISION10 | 첫 적용 영역 | 기억 영역 | 작성자 | 기능 수가 가장 적고 SSE 가 없어 도구 연결만 확인하기 좋다 |
| DECISION11 | 웹의 경로별 타입 호출 | 경로 틀과 인자를 받는 새 함수 `callContract`. 중계 경로는 브라우저 쪽에서 스키마 타입을 쓴다 | 작성자 | 값이 채워진 경로 문자열로는 계약의 경로 키를 고를 수 없다 |
| DECISION12 | 계약 도구를 두는 곳 | Redocly 와 `openapi-typescript` 는 `web` devDependencies, 조각 스크립트는 의존성 없는 Node | 작성자 | 루트에 `package.json` 이 없고 조각 검사는 의존성을 설치하지 않은 PR 에서도 돈다 |
| DECISION13 | 계약 파일을 나누는 단위 | 영역마다 폴더, 그 안은 도메인마다 파일 하나. 경로와 스키마를 같은 파일에 둔다 | 사용자 2026-12-26 | 영역 파일 하나가 6천 줄을 넘어 고칠 곳을 찾기 어렵고, 같은 영역의 PR 끼리 한 파일에서 부딪힌다 |
