# Control Plane API 계약

Control Plane API 의 요청과 응답 모양을 적은 OpenAPI 3.0.3 계약이다. 이 계약이 원본이다.
사람이 읽는 API 문서가 아니라 백엔드, 웹, Hermes 플러그인을 고치는 에이전트끼리 맞추는 약속이다. 서버는 API 문서 화면을 내지 않는다.

요구와 결정은 [스펙](../docs/features/platform/api-contracts/spec.md), 구조는 [설계](../docs/features/platform/api-contracts/design.md), 장기 결정은 [ADR-20261204 / api-contracts](../docs/adr/ADR-20261204-api-contracts.md) 가 갖는다.

## 파일

| 파일 | 내용 |
| --- | --- |
| `control-plane/openapi.yaml` | 진입 파일. 버전, 보안 방식, 영역 파일의 경로를 `$ref` 로 묶는다 |
| `control-plane/common.yaml` | 둘 이상의 영역이 쓰는 공용 스키마와 `ErrorResponse`, `ErrorCode` |
| `control-plane/<영역>.yaml` | 영역의 경로와 그 영역만 쓰는 스키마 |
| `changes/<이름>.<등급>.md` | 아직 버전에 반영하지 않은 변경 조각 |
| `templates/java-record/` | 백엔드 빌드가 계약에서 Java 응답 record 와 enum 을 만들 때 쓰는 템플릿 |
| `.redocly.yaml`, `.redocly.lint-ignore.yaml` | lint 설정과 한정 예외 |

## 경로가 들어갈 영역

영역 파일 이름은 `scripts/docs/feature-areas.json` 의 영역 id 를 쓴다. 규칙은 위에서부터 처음 맞는 것이다.

| 순서 | 경로 | 영역 |
| --- | --- | --- |
| 1 | 첫 조각이 `internal` | `internal` |
| 2 | `api/v1` 다음 조각이 `admin` | `admin` |
| 3 | `api/v1` 아래 접두 표에서 가장 긴 접두 | 표의 영역 |

접두는 문자열이 아니라 경로 조각 단위로 비교하고, 경로 변수는 이름을 보지 않고 자리만 본다. 아래 접두는 `api/v1` 다음 조각부터 적는다.

| 접두 | 영역 |
| --- | --- |
| `ai-subscriptions`, `usage` | `admin` |
| `agents`, `workspace`, `work-log`, `work-tree` | `agent` |
| `agents/{}/proactive-check`, `agents/{}/event-watches`, `briefing`, `follow-ups`, `tasks` | `proactive` |
| `chat`, `artifact-vault`, `finished-work`, `task-catalog`, `use-cases` | `chat` |
| `chat/conversations/{}/memory-uses`, `memories`, `memory`, `memory-captures`, `memory-collections`, `memory-documents`, `task-knowledge` | `memory` |
| `connections`, `connector-actions`, `connector-grants`, `connectors`, `file-sends`, `product-offers` | `connectors` |
| `browser` | `browser` |
| `notifications`, `push`, `signin`, `me` | `platform` |

새 접두를 쓰는 PR 은 이 표에 한 줄을 더한다.

## API 를 바꾸는 순서

1. 계약을 먼저 고친다. 경로, 메서드, 요청과 응답 칸이 원본이다.
2. 백엔드 컨트롤러를 계약에 맞춘다. 경로나 메서드가 계약과 다르면 `ContractPathsTest` 가 실패한다.
3. 오류 code 를 더하면 `common.yaml` 의 `ErrorCode` 에 같은 이름을 더한다. `ErrorCodeContractTest` 가 두 목록을 대조한다.
4. 변경 조각을 더한다(아래).

계약의 규칙은 아래와 같다.

- 경로마다 영역 tag 를 단다.
- 공용 모델과 enum 은 독립 스키마로 두고 `$ref` 로 연결한다. inline enum 과 `allOf` 상속은 쓰지 않는다.
- 여러 조각을 받는 경로 변수(`{*path}`)는 `{path}` 로 적고 그 매개변수에 `x-multi-segment: true` 를 단다.
- WebSocket 연산에는 `x-websocket: true` 를 단다.
- 받은 본문을 그대로 넘기는 `/internal` 중계 경로는 본문을 `{}` 로 적는다.
- `ErrorCode` 는 응답 스키마가 `$ref` 하지 않는다. 응답의 `code` 는 `type: string` 이다.
- 새 정형 응답은 칸을 모두 적는다. 받은 본문을 그대로 넘기는 경로만 본문을 `{}` 로 둔다.

## lint

```bash
# cwd: 저장소 root
pnpm --dir web contracts:lint
```

Redocly 의 strict 규칙을 쓰고 경고도 실패로 본다. 서버 주소를 적지 않으므로 `no-empty-servers` 하나만 끈다.
한정한 예외는 `.redocly.lint-ignore.yaml` 에 까닭과 함께 있다. 새 예외를 더할 때도 규칙을 끄지 않고 그 경로나 스키마만 올린다.

## 응답 검사와 웹 타입 생성

- 기억, 브라우저, 플랫폼, 에이전트, 먼저 살펴보기 영역의 MockMvc 테스트가 `OpenApiResponseContract` 로 상태 코드와 본문을 대조한다. 항상 오는 필드는 `required` 에 넣고, null 로 오는 필드는 `nullable: true` 로 표시한다. 계약 밖 필드는 검사 로그에 경고로 남긴다.
- 관리자 영역에서는 MockMvc와 실제 HTTP 통합 테스트로 구독, 사용량을 포함한 관리자 경로의 응답을 대조한다. 웹은 계약에 적힌 경로와 메서드를 쓰고 응답을 생성 타입으로 읽는다.
- 대화 영역은 `/api/v1/chat/conversations`, `/api/v1/chat/messages` 처럼 api/v1/chat 으로 시작하는 경로의 응답을 대조한다. 같은 테스트가 다른 영역 경로도 부르므로 `ChatResponseContract` 가 이 경로만 고르고, 그 아래의 기억 영역 경로(`memory-uses`)는 뺀다. api/v1/chat 밖의 대화 영역 경로(보관함, 끝난 일, 사용 사례, 맡길 일 목록)도 같은 검사가 고른다.
- 플러그인 연결 영역은 연결, 단추 연결, 승인 요청, 상시 허락, 플러그인 목록, 상품 카드 경로의 응답을 MockMvc 와 HTTP 통합 테스트에서 대조한다. 같은 테스트가 관리자, 대화 영역 경로도 부르므로 `ConnectorsResponseContract` 가 이 영역 경로만 고른다.
- 개인 작업 지식 경로(`/api/v1/task-knowledge`)는 HTTP 통합 테스트(`McpKnowledgeToolTest`)가 기억 영역 계약과 응답을 대조한다. 같은 테스트가 도구 호출 경로도 부르므로 이 경로만 고른다.
- 내부 경로(`/internal`)는 `InternalResponseContract` 가 Hermes 플러그인, 커넥터 실행기, 운영 배포가 받는 응답을 대조한다. 본문을 그대로 넘기는 플러그인 중계(`/internal/connector-relay`)는 뺀다. profile 토큰 필터가 본문 없이 내는 401 은 각 연산에 본문 없는 응답으로 적는다. 화면에서 온 요청(`Origin` 헤더)을 끊는 본문 없는 403 은 같은 경로의 처리기 403 과 모양이 달라 적지 않고, 검사도 그 응답만 보지 않는다.
- 응답 칸이 Java enum 값을 그대로 내면 계약 enum 으로 적고, 영역의 enum 대조 테스트(`ChatWorkEnumContractTest`, `ConnectorsEnumContractTest`, `TaskKnowledgeEnumContractTest`, `InternalEnumContractTest`, `AdminEnumContractTest`)가 값 집합을 대조한다.
- Java 가 enum 이 아니라 문자열 상수나 값 목록으로 정한 칸도 공용 enum 스키마로 적는다. 대조 테스트가 그 클래스의 공개 문자열 상수나 목록과 값 집합을 대조한다. 웹이 이 칸을 아는 값으로 좁혀 읽으면 `SameValues` 로 생성 타입과 같은지 타입 검사가 본다.
- `null` 일 수 있는 객체 칸은 `oneOf` 로 그 스키마와 `{type: string, nullable: true, enum: [null]}` 을 함께 적는다. OpenAPI 3.0 은 `$ref` 옆의 `nullable` 을 무시하고, 응답 검사기는 `allOf` 안의 객체 제약을 바깥 `nullable` 로 풀지 않는다.
- `pnpm --dir web contracts` 는 `control-plane/openapi.yaml` 을 읽는다. 웹 타입은 공용 패키지의 `web/packages/shared/build/contracts/` 에 만든다. 앱의 `web/src/lib/contracts/generated/` 에서는 같은 타입을 다시 내보내고 오류 code 목록과 SSE 이벤트 타입을 함께 만든다. `CONTRACTS_DIR` 로 계약 폴더를 지정할 수 있다.

## Java 응답 record 생성

백엔드 빌드가 2단계로 옮긴 영역의 응답 record 와 enum 을 계약에서 만든다. 생성할 스키마 목록은 `backend/build.gradle.kts` 의 `contractModels` 설정에 둔다.

| 영역 | 생성하는 응답 |
| --- | --- |
| 기억 | 기억과 개인 작업 지식 |
| 할 일 | 공통 계약의 할 일과 확인 카드, 대화 계약의 할 일 목록 항목 |
| 플러그인 연결 | 연결, 플러그인 목록, OAuth와 상시 허락 |
| 공통 | 오류, 연결 상태와 바인딩, 승인과 상품 제안. 승인에 붙는 원고, 금융, 주문서와 결제 카드 표시 모델, 끝난 일과 실행 트리가 함께 쓰는 첨부 응답, 도구 묶음 응답도 포함한다 |
| 대화 | 끝난 일 |
| 에이전트 | 실행 트리 |
| 관리자 | 도구 묶음 목록 |

- 생성 작업은 영역 파일마다 하나(`generateContract<영역>`)이고 `compileJava` 가 그 작업에 기댄다. 결과는 `backend/shared/build/generated/openapi/<영역>` 에 생기고 커밋하지 않는다.
- 패키지는 `com.bifos.assistant.shared.contract.<영역 파일 이름>` 이다. 컨트롤러는 이 record 를 돌려주고, 칸을 채우는 코드만 직접 쓴다. `GeneratedResponseTypesTest` 가 옮긴 영역의 컨트롤러가 생성 타입만 돌려주는지 본다.
- 이름이 `Request` 로 끝나는 스키마는 만들지 않는다. 요청 record 는 Bean Validation 을 달아 직접 쓴다. 요청 칸의 값이 계약 enum 이면 생성 enum 을 그 칸의 타입으로 쓴다.
- 시각(`format: date-time`)은 `Instant`, 날짜는 `LocalDate`, `uuid` 는 `UUID` 가 된다. 필수 칸의 `null`은 응답에 남긴다. 생략할 수 있고 `null`을 허용하지 않는 칸은 값이 없으면 생략한다. 공통 오류 응답의 `reason`이 그 예다.
- 생성 record의 로그에 남길 칸은 스키마의 `x-log-fields`에 적는다. 할 일과 확인 카드는 식별자와 상태만 남긴다.
- 칸 안에 enum 값을 바로 적지 않는다. 템플릿이 칸 안의 enum 타입을 만들지 않아 컴파일이 실패한다. 독립 스키마로 빼고 `$ref` 로 가리킨다.
- 스키마 이름은 Java 최상위 클래스 이름이 되므로 운영 코드 전체에서 하나여야 한다(rule-45). 같은 값을 가진 직접 쓴 클래스는 지우고 생성 타입을 쓴다. 뜻이 다른 클래스와 겹치면 스키마 이름에 `View` 를 붙인다.
- 영역 파일이 다른 파일의 스키마를 `$ref` 로 가리키면 그 스키마는 가리킨 쪽 영역의 생성 작업이 만든다. 그 영역을 먼저 옮기고 `importMappings` 로 클래스를 가리킨다.
- 상품 원문과 선택 값은 임의의 JSON을 그대로 전달하므로 Jackson의 `JsonNode`로 매핑한다.
- 백엔드 이미지는 저장소 root 를 `repo` build context 로 받아 `contracts/` 를 빌드 단계에 복사한다(`backend/Dockerfile`).

## 버전과 변경 기록

- 계약 버전은 `control-plane/openapi.yaml` 의 `info.version` 이고 MAJOR.MINOR.PATCH 다. 첫 계약은 1.0.0 이다.
- `info.description` 맨 위에 `X.Y.Z 은 …` 기록 줄이 새것이 위로 쌓인다.
- PR 은 버전 줄과 기록 줄을 직접 고치지 않는다. 대신 `changes/<이름>.<등급>.md` 를 더한다. 이름은 브랜치 이름에서 `jon890/` 을 뺀 슬러그이고, 본문은 기록 줄에 들어갈 한 줄 문장이다. 진입 파일의 `description: |` 자리는 그대로 둔다.
- 계약(`control-plane/`)을 바꾼 PR 은 새 조각이 있어야 하고, 조각만 더하고 계약을 바꾸지 않은 PR 은 실패한다. 설명만 바꿔도 조각을 더한다.
- 조각은 더하기만 한다. 이미 main 에 있는 조각을 지우거나 고치면 실패한다.
- 검사는 CI 의 `quality` 잡이 `scripts/contracts/changes.ts check` 로 돌린다.
- main 에 조각이 들어오면 `version-contract` workflow 가 조각을 들어온 순서대로 버전과 기록 줄에 반영하고, 조각을 지운 버전 PR 을 연다. 버전 PR 의 head 브랜치는 `contract-version` 이고, 작성자는 저장소 변수 `CONTRACT_BOT_LOGIN` 의 봇 계정이다. 둘 중 하나만 맞으면 실패다. 같은 봇이 여는 플러그인 버전 PR(`plugin-version` 브랜치)은 계약을 바꾸지 않으므로 일반 PR 규칙으로 본다([`connectors/README.md`](../connectors/README.md) 의 "버전과 바뀐 점").
- 버전 PR 이 CI 를 통과하면 `version-automerge` workflow 가 머지한다. 사람이 커밋을 더했거나 아래 결과와 다르면 머지하지 않고 까닭을 PR 댓글로 남긴다.
- 버전 PR 의 변경은 그 base 에서 `scripts/contracts/changes.ts apply` 를 돌린 결과와 같아야 한다. 계약 본문이나 다른 파일을 함께 바꾸면 실패다.

### 등급 기준

| 등급 | 변경 |
| --- | --- |
| `major` | 필수 칸 삭제, 타입 변경, enum 값 추가와 삭제, 기존 상태 코드 의미 변경 |
| `minor` | 선택 칸과 새 경로 추가, 오류 code 값 추가 |
| `patch` | 설명만 바꿈 |
