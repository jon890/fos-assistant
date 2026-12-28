# Control Plane API 계약

Control Plane API 의 요청과 응답 모양을 적은 OpenAPI 3.0.3 계약이다. 이 계약이 원본이다.
사람이 읽는 API 문서가 아니라 백엔드, 웹, Hermes 플러그인을 고치는 에이전트끼리 맞추는 약속이다. 서버는 API 문서 화면을 내지 않는다.

요구와 결정은 [스펙](../docs/features/platform/api-contracts/spec.md), 구조는 [설계](../docs/features/platform/api-contracts/design.md), 장기 결정은 [ADR-20261204 / api-contracts](../docs/adr/ADR-20261204-api-contracts.md) 가 갖는다.

## 파일

| 파일 | 내용 |
| --- | --- |
| `control-plane/openapi.yaml` | 진입 파일. 버전, 보안 방식, 도메인 파일의 경로를 `$ref` 로 묶는다 |
| `control-plane/<영역>/<도메인>.yaml` | 도메인의 경로와 그 도메인만 쓰는 스키마 |
| `control-plane/<영역>/common.yaml` | 같은 영역의 여러 도메인이 쓰는 스키마 |
| `control-plane/common/<도메인>.yaml` | 둘 이상의 영역이 쓰는 스키마. `ErrorResponse` 와 `ErrorCode` 는 `error.yaml` 에 있다 |
| `control-plane/<영역>/README.md` | 그 영역만의 응답 검사 |
| `changes/<이름>.<등급>.md` | 아직 버전에 반영하지 않은 변경 조각 |
| `templates/` | 계약에서 Java 응답 record 를 만드는 템플릿과 [그 규칙](templates/README.md) |
| `.redocly.yaml`, `.redocly.lint-ignore.yaml` | lint 설정과 한정 예외 |

## 경로가 들어갈 영역

영역 폴더 이름은 `scripts/docs/feature-areas.json` 의 영역 id 를 쓴다. 규칙은 위에서부터 처음 맞는 것이다.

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

## 경로와 스키마가 들어갈 도메인 파일

영역을 정한 뒤 그 폴더에서 파일을 고른다.

1. 앞부분이 같은 경로가 이미 있는 파일에 넣는다. `grep -rn '<경로의 앞부분>' contracts/control-plane/<영역>/` 으로 찾는다.
2. 없으면 그 경로를 처리하는 백엔드 패키지나 `docs/features/<영역>/` 의 기능 이름으로 새 파일을 만든다. 이름은 소문자와 하이픈으로 쓴다.
3. 새 경로는 `openapi.yaml` 의 `paths` 에 `$ref` 한 줄로 잇는다.
4. 스키마는 쓰는 경로와 같은 파일에 둔다. 다른 도메인도 쓰게 되면 `<영역>/common.yaml` 로, 다른 영역도 쓰게 되면 `common/<도메인>.yaml` 로 옮긴다. 그 스키마가 가리키는 스키마도 함께 옮긴다.

도메인 파일은 자기 파일과 자기 영역의 `common.yaml`, 공용 폴더 `common/` 만 `$ref` 로 가리킨다. `test/repo/contract-files.test.ts` 가 파일 자리와 이 규칙을 검사한다.
한 파일이 800줄 안팎을 넘으면 도메인을 더 나눌 수 있는지 본다.

## API 를 바꾸는 순서

1. 계약을 먼저 고친다. 경로, 메서드, 요청과 응답 칸이 원본이다.
2. 백엔드 컨트롤러를 계약에 맞춘다. 경로나 메서드가 계약과 다르면 `ContractPathsTest` 가 실패한다.
3. 오류 code 를 더하면 `common/error.yaml` 의 `ErrorCode` 에 같은 이름을 더한다. `ErrorCodeContractTest` 가 두 목록을 대조한다.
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

- 모든 영역의 테스트가 상태 코드와 본문을 계약과 대조한다. 기본은 MockMvc 테스트의 `OpenApiResponseContract` 이고, 대조할 경로를 따로 고르는 영역은 그 폴더의 `README.md` 가 적는다.
- 항상 오는 필드는 `required` 에 넣고, null 로 오는 필드는 `nullable: true` 로 표시한다. 계약 밖 필드는 검사 로그에 경고로 남긴다.
- 응답 칸이 Java enum 값을 그대로 내면 계약 enum 으로 적고, 영역의 enum 대조 테스트(`ChatWorkEnumContractTest`, `ConnectorsEnumContractTest`, `TaskKnowledgeEnumContractTest`, `InternalEnumContractTest`, `AdminEnumContractTest`)가 값 집합을 대조한다.
- Java 가 enum 이 아니라 문자열 상수나 값 목록으로 정한 칸도 공용 enum 스키마로 적는다. 대조 테스트가 그 클래스의 공개 문자열 상수나 목록과 값 집합을 대조한다. 웹이 이 칸을 아는 값으로 좁혀 읽으면 `SameValues` 로 생성 타입과 같은지 타입 검사가 본다.
- `null` 일 수 있는 객체 칸은 `oneOf` 로 그 스키마와 `{type: string, nullable: true, enum: [null]}` 을 함께 적는다. OpenAPI 3.0 은 `$ref` 옆의 `nullable` 을 무시하고, 응답 검사기는 `allOf` 안의 객체 제약을 바깥 `nullable` 로 풀지 않는다.
- `pnpm --dir web contracts` 는 `control-plane/openapi.yaml` 을 읽는다. 웹 타입은 공용 패키지의 `web/packages/shared/build/contracts/` 에 만든다. 앱의 `web/src/lib/contracts/generated/` 에서는 같은 타입을 다시 내보내고 오류 code 목록과 SSE 이벤트 타입을 함께 만든다. `CONTRACTS_DIR` 로 계약 폴더를 지정할 수 있다.

## 버전과 변경 기록

- 계약 버전은 `control-plane/openapi.yaml` 의 `info.version` 이고 MAJOR.MINOR.PATCH 다. 첫 계약은 1.0.0 이다.
- `info.description` 맨 위에 `X.Y.Z 은 …` 기록 줄이 새것이 위로 온다. 최근 다섯 줄만 남기고, 그보다 옛 기록은 `git log -p` 로 본다(사용자 결정 2026-12-28).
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
