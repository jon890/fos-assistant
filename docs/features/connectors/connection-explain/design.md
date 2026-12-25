# 연결하기 전과 뒤에 할 수 있는 일과 비밀값 보관 설명 기술 설계

스펙: [spec.md](spec.md)

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | 연결 카드 응답의 `examples`. 플러그인이 선언한 사용 사례(`use_cases`)의 제목을 앞에서 셋까지 준다 |
| REQ2 | 연결 카드 응답의 `actionSummary` |
| REQ3 | 연결 카드 응답과 연결 응답의 `secretCopied`. 비밀 칸과 단추 연결의 유무는 지금 있는 칸(`fields`, `oauth`)으로 안다 |
| REQ4 | 카탈로그 응답이 이미 주는 도구의 위험도와 `guarded` 로 화면이 묶는다 |
| REQ5 | `GET /api/v1/use-cases` 와 목록 카드의 예시 컴포넌트를 다시 쓴다 |
| REQ6 | 연결 응답의 상태, 바인딩, `auth.reconnectRequired`, `attachment` 로 화면이 정한다. 첫 설치 호출이 실패해 멈췄고 서버가 다시 할 예정이 아닌 바인딩은 `installStalled` 로, 확인만 실패해 멈춘 바인딩은 `preparing` 이 거짓인 것으로 안다. `attachment` 의 실패 기록은 Control Plane 을 다시 띄우면 사라지지만 이 칸은 바인딩에서 셈하므로 남는다. 기본 비서의 바인딩은 다시 띄우면 처음부터 다시 붙여 보므로 준비하는 중으로 돌아간다 |
| REQ7, REQ8 | 화면만 바꾼다 |
| REQ9 | `AgentCapabilities.detachedConnectors`. 지시문의 "맡길 수 있는 에이전트" 줄과 `agent_list` 의 `detached_connectors` 가 같은 값을 쓴다 |

## 서버가 정하는 값

### 실행 방식

`ConnectorToolPolicies.actionSummary` 가 manifest 하나에서 정한다. 도구 호출의 판정([돈이 나가는 일만 승인하는 결정](../../../adr/ADR-20261203-money-only-approval.md))과 같은 구분이다.

1. 도구를 선언하지 않은 판이면 `UNDECLARED` 다
2. `WRITE`, `DESTRUCTIVE` 도구가 있으면 바로 하는 일이 있다. 선언하지 않은 도구도 받는 플러그인(`default_tool_policy: ask`)은 그 도구가 무엇을 바꿀지 알 수 없어 바로 하는 일이 있다고 본다. 정책을 읽지 못한 도구도 같다
3. `FINANCIAL`, `PURCHASE` 도구는 보호 선언(`execution_guard`)이 여는 것만 승인받아 하는 일로 센다
4. `SENSITIVE` 는 바꾸지 않는 조회라 `READ` 와 같게 본다

### 값의 사본

`ConnectionSecretCopies.copied` 가 정한다. 붙일 때 값을 에이전트 profile 에 두는 조건과 같다([사용자 비밀값 보관 설계](../../platform/user-secret-store/design.md) 의 "PR3 원격 중계").

| 연결 | 값 |
| --- | --- |
| 로컬 플러그인, 연결 값이 없는 플러그인 | 거짓 |
| Control Plane 이 중계하는 원격 플러그인 | 거짓. 아래 두 줄은 예외다 |
| 중계 목록을 받기 전에 저장한 옛 원격 연결 | 참 |
| 중계 목록은 받았지만 반영을 확인하지 못한(`READY` 가 아닌) 바인딩이 있음 | 참. 다시 등록하거나 확인해도 중계 설치가 끝날 때까지 옛 사본이 남을 수 있다. 처음 붙는 연결도 반영 전까지 참이다 |
| 중계하지 못하는 원격 플러그인 | 참 |
| 선언을 읽지 못하거나 카탈로그에 없음 | 참 |

카탈로그 캐시를 읽으므로 연결 화면을 열 때마다 대시보드를 더 부르지 않는다.
카탈로그에 없는 플러그인의 연결 카드는 값을 받지 않으므로 `examples` 는 빈 목록, `actionSummary` 는 null, `secretCopied` 는 거짓이다.

### 떨어진 연결

`connector_connection.fields` 의 `detachedAgent`(사용자가 직접 떼어 붙은 곳이 없어졌을 때 마지막으로 뗀 에이전트)를 읽는다. 다시 붙이는 설치가 거절되지 않고 끝나거나 연결을 끊으면 지워지는 값이라 따로 관리할 상태가 없다. 설치를 보내는 동안에는 값이 남아 있으므로 붙은 줄이 있는 연결은 뺀다([연결한 서비스를 기본 비서가 직접 쓰기 설계](../primary-connections/design.md)).
목록에 있는 비공개 에이전트의 주인들로 연결을 한 번 읽고, 독립 기능 플러그인(`needsShell`)의 이름만 남긴다. 에이전트가 비공개이고 주인이 연결의 주인과 같으며 연결이 `READY` 일 때만 싣는다. 뗀 뒤 그룹에 공개하면 주인의 서비스 이름이 다른 사람에게 보이고, `READY` 가 아니면 다시 붙이지 못하기 때문이다. 카탈로그를 읽지 못하면 비운다.
뜻풀이는 그 서비스의 일을 부탁받으면 다른 방법을 찾거나 되묻기 전에 떨어진 사실과 다시 붙일 화면부터 알리라고 한다. 사실만 적었을 때는 세 번 가운데 한 번은 직무부터 묻고, 한 번은 떨어진 에이전트에게 그대로 맡겼다(2026-12-25, Claude Sonnet 5.6). 어느 일이 그 서비스의 일인지는 모델이 정한다.
화면의 에이전트 목록 응답에는 이 값을 싣지 않는다. 에이전트 상세가 이미 붙일 수 있는 연결을 보인다.

### 준비하는 중인 연결

떨어졌다가 다시 붙어 준비하는 중인 연결은 `connector_list` 가 `pending` 과 남은 시간으로 알린다([플러그인 연결](../connector/flow.md#준비하는-중임을-알리기)). 맡길 수 있는 에이전트의 줄에는 "연결이 떨어짐" 과 같은 자리에 "준비하는 중: 서비스 이름(남은 분)" 이 붙고, `agent_list` 는 `preparing_connectors` 로 준다. 둘 다 `AgentCapabilities.preparingConnectors` 를 쓴다. 반영이 실패했거나 멈췄거나 서버가 이어 가지 않는 연결은 싣지 않는다. 화면의 에이전트 목록 응답에는 싣지 않는다.

## 실패와 일관성

- 카탈로그를 읽지 못해도 연결 카드와 연결 화면의 다른 칸은 그대로 답한다.
- 실행 방식은 플러그인 선언에서, 사본은 선언과 연결에서 읽을 때마다 정한다. 저장하지 않아 어긋날 값이 없다.
- 웹이 모르는 실행 방식 값을 받으면 줄을 그리지 않고, `secretCopied` 가 없으면 참으로 읽는다.

## PR 나눔

| PR | 담는 것 | 충족하는 요구 |
| --- | --- | --- |
| PR1 | 계약, 서버가 주는 값, 비서에게 알리는 글, 웹이 응답을 읽는 타입, 개인정보 안내 문서 | REQ9, 나머지의 재료 |
| PR2 | 연결 카드, 연결 하나의 화면, 목록 카드, 저장한 로그인 배지, 데이터 보관 안내 화면 | REQ1 부터 REQ8 |

## 검증 전략

| 볼 것 | 검사 |
| --- | --- |
| 위험도 조합마다 실행 방식 | `ConnectorToolPoliciesTest` |
| 사본이 남는 연결 | `ConnectionSecretCopiesTest` |
| 카드와 연결 응답의 모양 | `WorkResponseContractTest`, `ChatWorkEnumContractTest`, `ConnectorConnectionControllerTest`, `ConnectorHandoffEndpointTest` |
| 직접 뗀 연결이 목록에 생기고 다시 붙이면 없어진다 | `ConnectionAttachmentsTest`, `DelegationTargetsInstructionsTest` |
| 상태마다 머리 글, 도구 묶기, 문장 | 웹 `connection-explain.test.ts` |
| 카드와 연결 화면이 두 폭에서 보인다 | 브라우저 `connection-explain.spec.ts`, `connection-card.spec.ts` |
| 비서가 떨어진 연결을 사실대로 말한다 | 실제 모델로 세 번 이상 확인한다 |
