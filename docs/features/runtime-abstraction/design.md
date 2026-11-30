# Agent Runtime 을 바꿔 끼우기 기술 설계

스펙은 [`spec.md`](spec.md) 다. 이 설계의 DECISION 번호는 이 파일의 것이고, 스펙의 결정은 「스펙 DECISION」 으로 가리킨다.

**이 설계는 PR1(실행 port 정리), PR2(ACP 구현과 ZeroClaw), PR3(관리자 화면과 ZeroClaw 토큰)을 구현할 만큼 정한다. PR3b 부터는 방향만 정한다.**
ACP 로 무엇이 되는지는 2026-11-28 에 두 런타임을 실제로 띄워 확인했다. ZeroClaw 0.9.0 은 여덟 항목을 모두 쟀고 OpenClaw 는 구독 로그인을 마치지 못해 절반만 쟀다. 그래서 PR2 의 경계는 ZeroClaw 실측으로 정했다(스펙 DECISION22). 결과는 「ACP 구현」 의 「실측과 조건」 이 갖고, 재현 도구와 원본 기록은 운영 저장소가 갖는다.

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | 새 최상위 패키지 `runtime` 에 중립 port `AgentRuntime` 과 그 타입을 두고, 실행을 부르는 모든 곳이 `AgentRuntimes`(런타임 고르기)를 거쳐 부른다. Hermes 구현은 지금의 HTTP 구현과 사건 스트림을 감싼 어댑터다. 「인터페이스와 데이터」 가 계약을 갖는다 |
| REQ2 | [기능 파일](../runtime-abstraction.md)의 「하네스 설계 원칙 비교」 를 PR1 이 함께 올린다. 코드 없음 |
| REQ3 | PR2. `agent` 에 런타임 컬럼을 더하고(스펙 DECISION15) `Agent.runtimeTarget()` 이 그 값으로 대상을 만든다. 관리자 에이전트 수정 요청(`PATCH /api/v1/admin/agents/{code}`)이 런타임 이름을 받고, `agent.application` 의 `AgentRuntimeSetting` 이 스펙 DECISION18 의 주인 검사와 DECISION14 의 「꺼 둔 런타임은 고르지 못한다」 를 본다. 사용자 응답에는 런타임을 넣지 않는다. 관리자 화면의 고르는 자리는 PR3 이 더했다(「관리자 화면」) |
| REQ4 | PR2. `AgentRuntime` 의 ACP 구현(`acp` 패키지의 `AcpAgentRuntime`)이 제출, 사건, 결과를 맡고 PR1 의 port 계약 테스트를 통과한다. 실행 기록의 런타임 컬럼은 `RuntimeTarget.kind` 로 채운다. 모델과 토큰은 DECISION14, 세션 이어 가기와 「이어받지 못했다」 알림 줄은 「세션 번호」 를 따른다 |
| REQ5 | PR2. 지침과 기억은 지금처럼 `RunCommand.instructions` 로 온다. ACP 구현이 그 글을 메시지 앞에 붙여 보낸다(DECISION11) |
| REQ6 | PR2. ACP 구현의 `stop` 이 `session/cancel` 알림을 보내고, prompt 가 `stopReason: cancelled` 로 끝나면 취소 결과를 낸다. 부르는 쪽의 중지 흐름은 그대로다 |
| REQ7 | PR2. ACP 구현의 글 끼우기가 `SteerOutcome.REJECTED`(끼우지 않았다)로 답해 지금의 「다음 turn 으로 넘기기」 흐름을 탄다 |
| REQ8 | PR2. 런타임이 보내는 `tool_call` 과 `tool_call_update` 를 도구 시작과 끝 사건으로 옮긴다. 검색어는 `rawInput` 이 도구 내용으로 간다. 검색 자체는 런타임의 도구가 한다 |
| REQ9 | PR2. 런타임이 `initialize` 에서 이미지 입력을 알렸거나 설정이 `resource` 블록으로 보내게 했으면 사진을 함께 보낸다(DECISION15). 둘 다 아니면 사진이 든 `RunCommand` 를 런타임에 보내지 않고 `image_unsupported` 실패 결과로 답하고, 대화 turn 은 그 실패에 안내 줄을 남긴다 |
| REQ10 | PR2 는 ACP 구현이 `session/request_permission` 을 거절 선택지로 답하고, 거절한 요청을 실패한 도구 끝 사건으로 실행 기록에 남긴다(DECISION18). 런타임을 늘 묻게 설정하는 것은 운영 설정이다(「배포 조건」). PR4 는 권한 요청을 승인 카드로 옮기고 답을 기다린다(스펙 DECISION19) |
| REQ11 | PR2. Hermes 가 아닌 런타임의 `RuntimeTarget.unit` 은 주인 번호로 만든다. ACP 구현이 unit 마다 프로세스를 따로 띄우고 작업 디렉터리를 unit 으로 나눈다 |
| REQ12 | PR2. 프로세스 종료는 `interrupted`, 런타임의 로그인 요구는 `auth_required`, 그 밖의 오류는 `failed` 실패 결과로 답한다. 한도를 넘기면 취소를 보내고 `HERMES_RUN_TIMEOUT` 을 던진다. 다음 `submit` 이 프로세스를 다시 띄운다. `AgentRuntimes` 는 다른 런타임으로 바꿔 돌리지 않는다 |
| REQ13 | PR3b. OpenClaw 를 ACP 구현의 설정 한 벌과 `RuntimeKind` 값 하나로 붙인다. 미측정 항목을 먼저 다시 재고, 구현을 고쳐야 했던 곳은 기능 파일에 적는다 |
| REQ14 | PR4. 새 런타임이 Control Plane MCP 서버를 부를 때 「어느 실행이 불렀는지」 를 정하는 방법은 PR4 설계가 정한다. 두 런타임 모두 세션마다 넘기는 MCP 서버를 받지 않고, ZeroClaw 는 실행마다 다른 값을 MCP 요청에 넣지 못한다(「PR4 로 넘기는 것」) |
| REQ15 | PR4. Control Plane 도구의 승인 카드는 MCP 서버 쪽 판정이라 REQ14 가 되면 그대로 뜬다. 런타임이 묻는 권한은 REQ10 의 길이다 |
| REQ16 | PR5. 위임은 이미 Control Plane 의 `agent_delegate` 가 실행을 만들어 부르므로, 맡는 쪽 실행이 `AgentRuntimes` 로 가면 런타임을 넘는다. 결과 전달은 Control Plane 의 자동 turn 을 그대로 쓴다 |
| REQ17 | PR5. 코드 없음. 기능 파일에 표와 왕복 확인 결과를 적는다 |

## 책임과 경계

| 모듈 | 맡는 것 |
| --- | --- |
| `runtime`(새 최상위 패키지) | 중립 실행 port `AgentRuntime`, 그 타입, 대상의 런타임 종류로 구현을 고르는 `AgentRuntimes`. 아무 기능에도 기대지 않는다 |
| `hermes` | `AgentRuntime` 의 Hermes 구현(`hermes.infra`). Hermes 사건 이름과 상태 문자열을 중립 값으로 옮긴다. 지금의 `HermesRunsClient` 와 `HermesRunEventStream` 은 자기 타입(`HermesRunCommand`, `HermesRunResult`, `HermesRunLookup`, `HermesRunEvent`)과 함께 `hermes` 안의 내부 경계로 남아 이 구현만 부르고, 이 구현이 중립 타입과 서로 옮긴다(DECISION6). 나머지 Hermes port 는 그대로다(스펙 DECISION8) |
| `acp`(새 최상위 패키지, PR2) | `AgentRuntime` 의 ACP 구현. 런타임 프로세스를 띄우고 JSON-RPC 를 주고받아 ACP 의 세션과 사건을 중립 타입으로 옮긴다. `runtime` 과 `shared` 만 기댄다 |
| `agent` | `Agent.runtimeTarget()`. 에이전트가 지금 어느 런타임의 어느 격리 단위에서 도는지를 값 하나로 내준다. 런타임을 바꿔도 되는 에이전트인지는 `AgentRuntimeSetting` 이 본다 |
| `chat`, `orchestration`, `usage` | 실행을 부르는 곳. `AgentRuntimes` 와 `runtime` 의 타입만 쓴다 |

층 순서는 `crypto < runtime < acp < hermes < …` 로 둔다(`TopLevelPackageOrder`). `hermes` 와 `acp` 가 `runtime` 의 port 를 구현하고, 위 모듈이 `runtime` 을 부른다. `runtime` 은 구현을 모르고, `acp` 와 `hermes` 는 서로 모른다.

`runtime` 안의 역할 패키지는 층 규칙(`LAYER_DIRECTION`: domain 은 domain 만 쓴다)이 정한다.

| 패키지 | 타입 | 까닭 |
| --- | --- | --- |
| `runtime.domain.type` | `RuntimeKind` | 엔티티가 컬럼으로 저장하는 enum 이다 |
| `runtime.domain` | `RuntimeTarget`, `RunWait`, `ToolDetailScope`, `ToolDetailRedactor`, `TokenUsage`, `SubagentSessionUsage`, `WithheldToolContent` | `agent.domain`, `usage.execution.domain`, `usage.subagent.domain` 의 엔티티가 쓴다 |
| `runtime.application.port` | `AgentRuntime` | |
| `runtime.application.dto` | `RunCommand`, `RunImage`, `RunEvent`, `RunEventKind`, `RunResult`, `RunOutcome`, `RunLookup`, `SessionRuntime`, `SteerOutcome` | |
| `runtime.application` | `AgentRuntimes` | |

### 그대로 두는 Hermes 전용 자리

- 실행 경로 밖에서 주소와 profile 을 쓰는 기능(toolset, 스킬, 플러그인 붙이기, 성격 글, 모델 목록, 첨부 디렉터리, 원고 사본).
- **하위 에이전트 사용량 보정**(`SubagentUsageReconciler` 가 `hermes.infra` 의 provider 조회와 profile 기본 모델 조회를 부르는 부분). Hermes 내장 하위 에이전트에만 있는 일이고 새 런타임은 하위 에이전트를 끈다(스펙 DECISION17). port 의 `readSubagentUsage` 만 `runtime` 으로 옮기고 나머지는 Hermes 전용으로 남긴다.
- **실행 한도 설정**(`hermes.config.HermesProperties` 의 실행 제한 시간과 조회 간격). 자리와 이름을 바꾸지 않는다. ACP 설정의 한도는 설정 파일에서 Hermes 의 두 값을 가리켜 같은 값을 쓴다(DECISION13).

## 인터페이스와 데이터

### port

`AgentRuntime` 은 지금 `HermesRunsClient` 가 가진 동작과 사건 스트림을 갖고, 주소와 profile 이름 대신 `RuntimeTarget` 을 받는다.

| 동작 | 지금 | 바뀐 뒤 | 하지 못하는 구현이 내는 값 |
| --- | --- | --- | --- |
| 제출, 끝까지 기다리기 | `submit(HermesRunCommand)`, `awaitCompletion` | `RunCommand` 가 `RuntimeTarget` 을 갖는다 | 해당 없음. 모든 구현이 한다 |
| 사건 받기 | application 이 `HermesRunEventStream.open(…)` 을 직접 부른다 | `openEvents(target, runId, onEvent, onOpened, scope)`. scope 에 따라 가린 사건만 낸다 | 해당 없음 |
| 중지 | `stop(apiBaseUrl, profileName, runId)` | `stop(target, runId)` | 해당 없음 |
| 조회 | `lookupRun` | `lookupRun(target, runId)` | 다시 물을 곳이 없으면 `NOT_FOUND` |
| 세션 삭제 | `deleteSession` | `deleteSession(target, sessionId)` | 아무것도 하지 않는다 |
| 글 끼우기 | `steer` → `SteerOutcome` 셋 | 값을 더하지 않는다 | `REJECTED`. 지금 기본 구현과 같고 부르는 쪽이 다음 turn 으로 넘긴다 |
| 잃은 실행 정리, 실제로 돈 모델, 하위 에이전트 사용량 | 기본 구현이 있다 | 그대로 | 아무것도 하지 않거나 null |
| 런타임 종류 | 없음 | 구현마다 `kind()`. `AgentRuntimes` 가 이것으로 고른다 | |

### port 규약

부르는 쪽(대화 turn, 예약 작업, 위임, 실행 기록, 관리자 화면)은 `AgentRuntimes` 와 `runtime` 의 타입만 쓰고, 런타임 종류로 분기해 구현마다 다른 일을 하지 않는다. 구현마다 다른 것은 port 의 값이나 `RuntimeKind` 의 성질로 낸다. `acp` 밖이 ACP 구현을 기대지 않는 것은 rule-90, `hermes` 밖이 Hermes 실행 타입을 기대지 않는 것은 rule-89 가 지킨다.

| 받는 것 | 돌려주는 것 | 런타임이 못 주는 값 |
| --- | --- | --- |
| `RunCommand`(대상, 입력, 지침, 세션 번호, 모델 선택, 사진) | 실행 번호. 끝나면 `RunResult`(결과, 답, 세션 번호, 토큰, 실제로 돈 모델, 토큰 출처) | 세션을 이을 수 없으면 `sessionLost`. 대화가 고른 모델을 받지 않는 런타임은 `RuntimeKind.takesModelChoice()` 가 거짓이고 결과의 모델은 서버 설정 값이다 |
| 대상과 실행 번호 | 사건, 조회, 중지 | 「하지 못하는 구현이 내는 값」 열 |
| 세션 번호 | `continuesSession`: 이 런타임이 그 번호를 이어 갈 수 있는가 | 다른 런타임이 내준 번호를 그대로 돌려주는 구현(Hermes)이 거짓이다. 부르는 쪽은 새 번호를 정한다 |

토큰 출처(`TokenSource`)는 셋이다.

| 값 | 뜻 | 토큰 칸 |
| --- | --- | --- |
| `REPORTED` | 런타임이 정확한 값을 알려 주었다. 응답에 넣었거나 구현이 런타임의 기록에서 읽었다 | 채운다 |
| `UNAVAILABLE` | 런타임이 토큰을 주지 않는다 | 비운다 |
| `READ_FAILED` | 런타임의 기록을 읽어야 하는데 읽지 못했다 | 비운다. 구현이 경고 로그를 남긴다 |

### 타입

`RunCommand`, `RunEvent`, `RunResult`, `RunLookup` 은 새로 만드는 중립 타입이다. `hermes` 의 짝 타입(`HermesRunCommand`, `HermesRunEvent`, `HermesRunResult`, `HermesRunLookup`)은 내부 경계에 남고 `HermesAgentRuntime` 이 둘 사이를 옮긴다. 지금 `hermes.application.dto.RunEvent` 는 단순 이름이 겹치지 않게 `HermesRunEvent` 로 이름을 바꾼다.

| 타입 | 내용 |
| --- | --- |
| `RuntimeKind` | `HERMES`, `ZEROCLAW`(PR2). PR3b 가 OpenClaw 의 값을 더한다. 값마다 「대화가 고른 모델을 받는가」(`takesModelChoice`)를 갖는다 |
| `TokenSource` | 결과의 토큰을 어디서 얻었는지. 「port 규약」 의 표 |
| `RuntimeTarget` | `kind`, `location`, `unit`. 구현만 뜻을 안다. Hermes 구현에게 `location` 은 API server 주소, `unit` 은 profile 이름이다. ACP 구현은 `location` 을 쓰지 않고 `unit` 은 주인마다 다른 값이다 |
| `RunCommand` | `target`, `input`, `instructions`, `sessionId`, `provider`, `model`, `reasoningEffort`, `images`(`RunImage`). `provider` 와 `model` 을 함께 채우거나 비우는 규칙은 Hermes 구현이 검사한다 |
| `RunEvent` | `type` 문자열을 `RunEventKind`(답 조각, 중간 안내, 도구 시작, 도구 끝, 하위 에이전트 시작, 하위 에이전트 끝, 완료, 실패, 취소, 중단, 그 밖)로 바꾼다. 나머지 칸은 그대로다 |
| `RunResult` | `status` 문자열을 둘로 나눈다. `outcome`(`RunOutcome`: 성공, 실패, 취소)은 부르는 쪽이 분기에 쓰고, `statusLabel` 은 실행 기록의 오류 코드와 로그에 그대로 적는 글자다. 「provider 계정이 막힘」 접두 문자열 검사는 Hermes 구현으로 옮기고 결과에는 불리언으로 남긴다. 나머지 칸은 그대로다. PR2 가 `sessionLost`(이어 가려던 세션을 잃고 새 세션으로 돌았는가)를, PR3 이 `tokenSource` 를 더한다 |
| `RunLookup` | 지금 `HermesRunLookup` 과 같은 세 상태(도는 중, 끝남, 모름)이고 끝난 결과를 `RunResult` 로 갖는다 |
| `RunImage`, `SessionRuntime`, `SteerOutcome`, `TokenUsage`, `SubagentSessionUsage`, `ToolDetailScope`, `ToolDetailRedactor` | 칸과 동작은 그대로이고 `hermes` 에서 패키지만 옮긴다(`HermesImage` 는 이름도 바꾼다). Hermes 의 내부 경계도 옮긴 타입을 쓴다 |

**`status` 는 지금 application 이 읽는다.** 취소인지 보는 곳(`ChatTurnRunner`, `AgentRunner`, `RecoveredRunRecorder`)과, 대문자로 바꿔 실행 기록의 오류 코드로 저장하거나 로그에 남기는 곳(`ChatTurnRunner`, `AgentRunner`, `StarterSuggestionService`, `RoomContext`, `RecoveredRunRecorder`)이 있다.
Hermes 구현은 `statusLabel` 에 지금 저장되는 것과 같은 글자를 넣어 데이터베이스의 오류 코드 값이 바뀌지 않게 한다. 새 런타임 구현은 Hermes 가 쓰는 이름(`FAILED`, `CANCELLED`, `INTERRUPTED`)에 맞춘다.

### 대상을 만드는 두 길

| 길 | 쓰는 곳 | 만드는 값 |
| --- | --- | --- |
| 지금 에이전트에서 | 새 실행을 보내는 곳(대화 turn, 예약 작업 turn, 위임, 추천 질문, 대화방 요약) | `Agent.runtimeTarget()` |
| 저장된 기록에서 | 이미 보낸 실행을 다시 부르는 곳. 재기동 복구와 위임 중지(실행 기록의 런타임과 profile 이름), 대화 삭제(세션 참조의 런타임과 profile 이름), 하위 에이전트 사용량 정리(작업 줄의 주소와 profile 이름), 잃은 실행 정리 | `Agent.runtimeTargetOf(저장된 종류, 저장된 unit)` 또는 저장된 값 셋으로 만든 `RuntimeTarget`. 에이전트의 런타임이나 profile 이 바뀐 뒤에도 그 실행이 돈 곳으로 간다 |

- 실행 기록의 profile 이름 컬럼에 `target.unit()` 을 적고(Hermes 는 지금 값과 같다), 런타임 컬럼에 `target.kind()` 를 적는다. 저장된 줄의 종류는 런타임 컬럼으로 읽는다. 컬럼이 생기기 전의 줄은 모두 `HERMES` 다.
- 부르는 쪽은 `unit` 을 저장하고, 같은지 비교하고, 그 값으로 조회할 수 있다(대화 삭제의 중복 빼기, 잃은 실행 정리의 조회, 사용량 정리의 「profile 이 바뀜」 판정). 뜻을 풀어 주소를 만들거나 Hermes 를 직접 부르는 데 쓰지 않는다.
- 주소와 profile 이름을 들고 다니는 `TurnRunRef`, `RunningDelegation` 은 `RuntimeTarget` 을 들게 바꾼다.

데이터베이스는 PR2 가 런타임 컬럼 둘(`agent.runtime`, `agent_execution.runtime`)을 더한다(스펙 DECISION15). 기본값이 `HERMES` 라 지금 있는 줄을 따로 채우지 않는다.
실행 기록의 사건 종류(`ExecutionEventType`)와 화면으로 가는 사건(`ChatEvent`)은 지금도 중립 이름이라 바뀌지 않는다. Hermes 사건 이름을 해석하는 일은 `ExecutionEventRecorder` 와 `ChatRunEvents` 에서 Hermes 구현으로 옮긴다.

## ACP 구현

PR2 가 넣었다. 코드는 `acp` 패키지에 있다.

| 클래스 | 맡는 것 |
| --- | --- |
| `AcpAgentRuntime` | port 구현. 실행 번호를 만들고 unit 마다 프로세스를, 실행마다 사건과 결과를 쥔다. 런타임 종류마다 이 클래스를 상속한 빈이 하나 있다(`ZeroclawAgentRuntime`) |
| `AcpUnit` | unit 하나의 프로세스와 그 위의 세션. initialize, 세션 열기와 불러오기, prompt, 권한 요청 답하기 |
| `AcpConnection` | 줄 단위 JSON-RPC 2.0. 양쪽이 모두 요청을 보내므로 답은 번호로 짝짓고 런타임이 먼저 보낸 것은 `AcpListener` 에 넘긴다 |
| `AcpRun` | prompt 한 번. `session/update` 를 `RunEvent` 로 옮겨 쌓고 끝나면 `RunResult` 를 낸다 |
| `AcpLauncher`, `ProcessAcpLauncher` | 설정의 명령으로 프로세스를 띄운다. 테스트는 가짜 런타임(`FakeAcpAgent`)으로 바꾼다 |
| `AcpProperties` | `assistant.runtime.acp.*` 설정 |
| `AcpUsageLedger`, `ZeroclawCostLedger` | ACP 응답 밖에 남는 사용량 기록. ZeroClaw 의 비용 기록 파일만 읽는다(PR3, 「토큰 기록」) |

### 실측과 조건

ZeroClaw 0.9.0 을 2026-11-28 에 일회용 환경에서 쟀다. 「조건부」 는 표준 그대로는 안 되고 오른쪽 칸의 방법으로만 된다는 뜻이다. 버전이 자주 바뀌므로 올리기 전에 같은 도구로 다시 잰다.

| 항목 | ZeroClaw 0.9.0 실측 | 설계가 두는 조건 |
| --- | --- | --- |
| 구독 로그인 | 조건부. 기기 코드 로그인은 옛 주소를 불러 실패하고, 브라우저 로그인 뒤 돌아온 주소를 붙여 넣어 끝낸다. 로그인 파일은 런타임 디렉터리에 암호화돼 남고 디렉터리마다 따로다 | 로그인은 운영 절차다(스펙 DECISION6). unit 마다 디렉터리를 따로 주고 한 번씩 로그인한다. 로그인 파일의 권한을 좁히는 것도 운영 절차다. 갱신은 만료가 멀어 재지 못했다 |
| ACP 기동 | 된다. initialize, session/new, session/prompt 가 답까지 가고 답이 `agent_message_chunk` 로 흐른다. 메모리는 40MiB 안팎이다 | 없음 |
| 모델 | 조건부. 모델과 reasoning effort 는 런타임 설정 파일에만 있고 ACP 로 고르지 못한다. ACP 응답에 모델도 토큰 수도 없다. 정확한 값은 런타임이 자기 디렉터리에 쓰는 사용량 파일에만 있다 | `RunCommand` 의 provider, 모델, effort 는 보내지 않는다. 모델은 운영이 런타임 설정에 Hermes 와 같게 맞춘다(스펙 DECISION12). 실행 기록은 DECISION14 를 따른다 |
| 지침 | 조건부. session/new 의 `systemPrompt` 는 오류 없이 무시된다. 작업 공간의 `AGENTS.md` 와 첫 메시지 앞에 붙인 글은 반영된다 | 지침을 메시지 앞에 붙인다(DECISION11). `AGENTS.md` 는 실행마다 달라지는 기억을 담지 못해 쓰지 않는다 |
| MCP | 조건부. 세션마다 넘기는 `mcpServers` 는 오류 없이 무시되고, 런타임 설정에 적은 HTTP 서버만 붙는다. 설정의 고정 머리말은 매 요청에 들어가지만 prompt 의 `_meta` 는 가지 않는다. 기본 수준에서 MCP 호출도 권한을 묻는다 | PR2 는 `mcpServers` 를 빈 목록으로 보낸다. 붙이는 것은 PR4 다(「PR4 로 넘기는 것」) |
| 웹 검색 | 된다. 런타임의 검색 도구가 권한 요청 없이 돌고 검색어가 `tool_call` 의 `rawInput.query` 로 온다. 답에 출처 링크가 붙었다 | 없음. 도구 사건으로 옮긴다 |
| 사진 입력 | 조건부. initialize 가 `image: false` 를 알리고 `image` 블록은 오류 없이 무시된다. `resource` 블록의 `blob` 으로 넣으면 사진 내용을 답한다(런타임 설정에서 vision 을 켰을 때) | 운영이 ZeroClaw 의 「사진을 `resource` 로 보낸다」 설정을 켜고 런타임 설정에서 vision 을 켠다(DECISION15). 켜지 않으면 알린 능력대로 「받지 못한다」 다 |
| 중지와 이어 가기 | 된다. `session/cancel` 뒤 prompt 가 `stopReason: cancelled` 로 끝나고 다음 prompt 가 돈다. 프로세스를 다시 띄워 `session/load` 하면 앞 대화를 `user_message_chunk` 와 `agent_message_chunk` 로 되풀이해 보내고 다음 답이 앞 내용을 안다 | 불러오는 동안 온 되풀이는 도는 실행이 없어 버린다 |
| 권한 요청 | 파일 쓰기와 외부로 보내기를 `session/request_permission` 으로 묻고, 거절하면 하지 않았다 | 모두 거절한다(REQ10) |

**OpenClaw 2026.11.10 은 미측정 항목이 남았다.** 구독 로그인을 마치지 못해 prompt 흐름을 돌리지 못했다.

| 구분 | 내용 |
| --- | --- |
| 쟀다 | 기기 코드 로그인이 코드를 낸다. `acp` 명령은 떠 있는 Gateway 에 붙는 다리다. initialize 와 session/new 가 된다. 세션마다 넘기는 `mcpServers` 는 오류로 거절한다. initialize 가 이미지 입력과 세션 불러오기를 알린다 |
| 미측정 | 지침 반영, 웹 검색, 사진 답, 중지, prompt 와 사건 흐름, 토큰, MCP 머리말, `session/load` 의 실제 동작 |
| 메모리 | Gateway 가 1GiB 한도에서는 뜨다가 종료되고 2GiB 한도에서 1.3~1.5GiB 를 쓴다. unit 마다 프로세스를 따로 두면(스펙 DECISION16) 사용자 수만큼 든다 |

미측정 항목은 PR3b 가 구독 로그인을 마친 뒤 같은 도구로 다시 재고 이 표를 채운다. `mcpServers` 를 오류로 거절하는 런타임이라 빈 목록을 보내도 되는지도 그때 본다.

### port 동작

| port | ACP |
| --- | --- |
| `submit` | unit 의 프로세스가 없거나 죽었으면 띄우고 initialize 한다. 세션을 정한 뒤 `session/prompt` 를 보내고 실행 번호를 돌려준다. 띄우지 못했거나 세션을 열지 못하면 `HERMES_RUN_FAILED` 다. 지난 turn 뒤에 죽은 프로세스였으면 다시 띄워 한 번 더 보낸다 |
| `openEvents` | 그 실행에 쌓인 사건을 처음부터 끝 사건까지 낸다. ACP 는 사건이 연결 하나로 오므로 스트림을 열기 전에 온 사건도 쌓아 둔다. 사건이 사람이 기다리는 한도만큼 없으면 읽기를 끝낸다(Hermes 사건 스트림의 읽기 한도와 같다). 런타임이 사건을 계속 보내며 끝나지 않아도 제출한 때부터 긴 한도가 지나면 읽기를 끝낸다. 스트림으로 받는 turn 은 읽기가 끝나야 결과를 기다리기 때문이다. 도구 내용은 낼 때 `ToolDetailRedactor` 로 가린다 |
| `awaitCompletion` | prompt 의 답을 제출한 때부터 센 한도까지 기다린다. 사건을 읽느라 쓴 시간도 한도에 든다. 넘기면 취소를 보내고 그 실행을 실패로 끝낸 뒤 `HERMES_RUN_TIMEOUT` 을 던진다 |
| `stop` | `session/cancel` |
| `steer` | `REJECTED`. ACP 에 표준이 없다 |
| `lookupRun` | 메모리에 있는 실행이면 도는 중이나 끝남, 없으면 `NOT_FOUND`. Control Plane 이 다시 뜨면 모두 `NOT_FOUND` 라 재기동 복구가 실패로 기록한다(스펙 DECISION21) |
| `deleteSession` | 아무것도 하지 않는다. ACP 에 세션을 지우는 표준이 없다. 세션은 런타임 디렉터리에 남고 지우는 일은 운영 절차다 |
| `readSessionRuntime` | 구현하지 않는다(null). 설정에 적은 모델과 provider 는 끝난 결과의 `runtime` 칸으로 낸다 |

사건과 끝은 이렇게 옮긴다.

| ACP | 중립 |
| --- | --- |
| `agent_message_chunk` | 답 조각 |
| `tool_call` | 도구 시작. 이름은 `title`(없으면 `kind`), 내용은 `rawInput` |
| `tool_call_update` 의 `completed`, `failed` | 도구 끝. 호출 번호마다 한 번만 낸다 |
| `session/request_permission` | 거절로 답하고 실패한 도구 끝 |
| 그 밖의 update(생각, 계획, 되풀이된 사용자 글) | 버린다 |
| `stopReason: end_turn` | 성공, 상태 글자 `completed` |
| `stopReason: cancelled` | 취소, `cancelled` |
| 그 밖의 `stopReason`, JSON-RPC 오류 | 실패, `failed`. 오류 코드가 「로그인 필요」(-32000)이면 `auth_required` |
| 연결이 끊김 | 실패, `interrupted`. 끝 사건은 중단이다 |

### 세션 번호

ACP 는 런타임이 세션 번호를 정한다. Control Plane 이 정한 번호(`fos-…`)를 받지 않는다.

- ACP 구현은 결과의 `sessionId` 에 `acp:<런타임 세션 번호>` 를 준다. 대화가 끝난 실행의 세션 번호를 저장하는 지금 흐름(`Conversation.rememberSession`)이 그 값을 다음 turn 에 다시 넘긴다. 새 테이블과 대응 표가 필요 없다.
- 실행 줄의 세션 칸에는 지금처럼 대화의 루트 세션(Control Plane 이 정한 번호)이 남는다.
- `acp:` 로 시작하는 번호만 「이어 가려던 세션」 으로 본다. 그 프로세스가 아는 세션이면 그대로 쓰고, 모르면 `session/load` 하고, 불러오지 못하면 새 세션을 만들어 결과에 `sessionLost` 를 켠다. 대화 turn 은 그 결과에 「앞 내용을 이어받지 못했다」 알림 줄을 답 앞에 남긴다(스펙 DECISION21).
- 그 밖의 번호(첫 turn 의 `fos-…`, 런타임을 바꾸기 전 Hermes 의 번호)는 새 세션으로 돌고 알림 줄을 남기지 않는다. 런타임을 바꾼 대화가 앞 내용을 모르는 것은 스펙 DECISION11 이 정한 동작이다.
- 런타임을 Hermes 로 되돌린 대화는 `acp:` 번호를 Hermes 에 보내지 않고 새 세션 번호를 정한다. 그대로 보내면 Hermes 가 그 번호를 결과로 되돌려 줘, 런타임을 다시 바꿨을 때 옛 세션이 이어진다.

### 띄우기와 설정

Control Plane 이 unit 마다 런타임을 자식 프로세스로 띄우고 표준 입출력을 붙든다. 명령은 서버 설정이 정하고 셸을 거치지 않는다. 명령과 작업 디렉터리의 `{unit}` 은 격리 단위로 바뀐다.
Control Plane 의 환경 변수는 물려주지 않는다. 비밀값이 들어 있기 때문이다. 그래서 명령은 절대 경로로 적고, 런타임에 필요한 환경은 그 명령(감싸는 스크립트 등)이 정한다.
프로세스 띄우기와 initialize 는 한 번에 하나만 한다. 한도 안에 답이 없거나 오류로 답하면 프로세스를 끝내고 그 제출을 `HERMES_RUN_FAILED` 로 실패시킨다.

| 설정(`assistant.runtime.acp`) | 뜻 |
| --- | --- |
| `enabled` | ACP 런타임 전체. 기본은 꺼짐이다. 꺼져 있으면 구현 빈이 없어 관리자가 고르지 못하고, 이미 그 런타임인 에이전트의 실행은 실패로 기록된다(스펙 DECISION14) |
| `run-timeout`, `background-run-timeout` | 실행 한도. Hermes 의 두 값을 가리킨다 |
| `handshake-timeout` | 프로세스를 띄운 뒤 initialize 와 세션 열기 한 번을 기다리는 한도. 기본 60초 |
| `runtimes.<종류>.command` | 띄우는 명령과 인자 |
| `runtimes.<종류>.cwd` | 세션을 열 때 런타임에 알리는 작업 디렉터리 |
| `runtimes.<종류>.model`, `provider` | 런타임 설정에 적은 모델. 실행 기록에 적는다. 비우면 `unknown` 으로 적는다. 새 런타임은 대화가 고른 모델을 받지 않으므로 그 값으로 채우지 않는다 |
| `runtimes.<종류>.image-as-resource` | 사진을 `resource` 블록으로 보낸다. 기본은 꺼짐이다(DECISION15) |
| `runtimes.<종류>.usage-file` | Control Plane 이 읽는 런타임의 사용량 기록 파일 자리. `{unit}` 은 격리 단위로 바뀐다. ZeroClaw 만 쓰고, 비우면 그 실행의 토큰을 읽지 못했다고 표시한다(DECISION14) |

프로세스는 처음 실행이 올 때 띄우고 Control Plane 이 내려갈 때 끝낸다. 쉬는 프로세스를 거두지 않는다. 쓰는 사람이 관리자와 평가 계정이라 unit 이 몇 개다.

**배포 조건.** 값과 절차는 운영 저장소가 갖는다.

- 런타임을 Control Plane 의 비밀값 파일이 보이지 않는 곳에서 띄운다. 런타임의 파일 읽기 도구는 작업 디렉터리 안에서 묻지 않고 돈다.
- unit 마다 런타임 디렉터리를 따로 주고 구독 로그인을 한 번씩 한다.
- 명령 실행, 파일 쓰기, 작업 디렉터리 밖 읽기를 늘 묻는 수준으로 설정한다(스펙 REQ10).
- 런타임의 기억, 예약, 메신저 채널, 스킬, 하위 에이전트를 끈다(스펙 DECISION17).
- 모델과 reasoning effort 를 Hermes 와 같게 맞추고 같은 이름을 `model` 설정에 적는다(스펙 DECISION12).
- ZeroClaw 는 `image-as-resource` 를 켜고 런타임 설정에서 vision 을 켠다(DECISION15).
- ZeroClaw 의 비용 기록을 켜 두고, unit 마다 그 파일(`costs.jsonl`)만 Control Plane 에 읽기 전용으로 보이게 한 뒤 그 자리를 `usage-file` 에 적는다(DECISION14).
- 배포한 뒤 ZeroClaw 런타임의 에이전트로 실제 실행을 한 번 왕복시킨다. 답 흐름, 요약 구역의 사실로 답하기, 웹 검색 표시, 중지, 다음 turn 이 앞 내용을 아는지, Control Plane 을 다시 띄운 뒤의 이어 가기를 본다.

### 토큰 기록

PR3 이 넣었다(스펙 DECISION23, 사용자 2026-11-30). ZeroClaw 는 ACP 응답에 모델도 토큰도 넣지 않고, 모델을 부를 때마다 비용 기록 파일에 한 줄을 덧붙인다. 한 줄에는 그 호출의 모델과 입력·출력·캐시 토큰, ACP 세션 번호(`conversation_id`)가 있다(ZeroClaw 0.9.0 의 `CostRecord`). 기록은 turn 안에서 쓰여 prompt 의 답보다 먼저 남는다.

- prompt 를 보내기 직전에 파일의 끝 자리를 기억하고, prompt 가 끝나면 그 뒤에 붙은 줄 가운데 같은 세션의 줄만 더한다. 같은 unit 의 다른 세션과 앞 turn 의 줄은 빠진다. 파일이 줄었으면 다시 쓴 것으로 보고 처음부터 읽는다.
- 더한 값은 결과의 토큰으로, 마지막 줄의 모델은 결과의 `runtime` 모델로 낸다. provider 는 서버 설정 값이다. 실행 기록은 지금처럼 결과의 토큰과 모델을 적는다.
- prompt 의 답에 사용량이 있으면 그 값을 쓰고 파일을 읽지 않는다.
- 파일 자리가 설정에 없거나, 파일이 없거나, 이 세션의 줄이 토큰 칸을 갖지 않거나, 읽지 못한 줄만 있으면 토큰을 비우고 `READ_FAILED` 로 낸다. 성공한 실행인데 이 세션의 줄이 없을 때도 같다. 모양이 바뀐 것으로 본다. 취소와 실패는 모델을 부르기 전에 끝났을 수 있어 줄이 없어도 `REPORTED` 의 빈 값이다.
- 실행 기록은 토큰 출처를 `agent_execution.token_source` 에 적는다.
- 파일 모양을 아는 코드는 `ZeroclawCostLedger` 하나다. `AcpRun` 은 `AcpUsageLedger` 로만 읽고 부르는 쪽은 `RunResult` 만 받는다.

### PR3b 로 넘기는 것

OpenClaw 재측정과 연결(REQ13), 답변 평가 20문항의 1차 숫자. OpenClaw 는 구독 로그인을 먼저 마쳐야 한다(사용자 몫). OpenClaw 는 ACP 의 `usage_update` 로 어림값을 보내므로 그때 `TokenSource` 에 어림값을 더할지 정한다.

### PR4 로 넘기는 것

두 런타임 모두 세션마다 MCP 서버를 받지 않으므로 Control Plane MCP 서버는 런타임 설정에 고정으로 적어야 한다. ZeroClaw 는 설정의 고정 머리말만 매 요청에 넣고 실행마다 다른 값은 넣지 못한다. 그래서 「어느 실행이 불렀는지」 는 unit 마다 다른 고정 값과 그 unit 에서 지금 도는 실행으로 정해야 한다. 한 unit 에서 실행 둘이 함께 돌 때 어떻게 나눌지는 PR4 설계가 정한다. ZeroClaw 는 MCP 호출도 권한을 물으므로 PR2 의 자동 거절이 그 호출을 막는다. PR4 가 Control Plane 도구의 권한 요청을 따로 다룬다.

## 관리자 화면

PR3 이 넣었다. 관리자 영역의 에이전트 상세(`/admin/agents/<code>`)만 런타임을 보인다. 가족이 보는 화면과 사용자 응답에는 런타임 이름이 없다(스펙 REQ3).

| 자리 | 동작 |
| --- | --- |
| 「관리」 절의 런타임 칸 | 관리자 응답의 `runtimeChoices` 가운데 고른다. 서버가 `AgentRuntimeSetting.choices` 로 계산해, 수정 요청이 받아 주는 값과 같다. Hermes 와 지금 런타임은 늘 들고, 다른 런타임은 관리자나 평가 사용자가 주인인 비공개 에이전트이고 서버에서 켠 것만 든다. 하나뿐이면 칸을 막고 까닭을 보인다. 고를 수 있으면 「다음 메시지부터 새 세션으로 돌아 앞 내용을 이어받지 못한다」(스펙 DECISION11)를 함께 보인다 |
| 「Hermes 에서만 쓰여요」 안내 | 런타임이 Hermes 가 아니면 상세 맨 위에 한 상자로 보인다. 성격, 연결, 도구, 스킬은 Hermes 에 설치하는 것이라 지금은 실행에 들어가지 않고, Hermes 로 되돌리면 다시 쓰인다고 적는다(스펙 DECISION9). 런타임 칸을 바꾸면 곧바로 바뀐다 |
| 대화의 모델 고르기 | 사용자 응답의 `modelSelectable` 이 거짓이면 입력창이 모델 단계 단추를 그리지 않는다. 값은 `RuntimeKind.takesModelChoice()` 다. 런타임 이름은 주지 않는다(스펙 DECISION12) |

## 실패와 일관성

- **동작이 바뀌지 않아야 한다.** PR1 은 이름과 자리를 옮기는 리팩터링이다. 커밋을 「타입과 port 를 옮기기만 하는 커밋」 과 「사건 이름과 상태 해석을 Hermes 구현으로 옮기는 커밋」 으로 나눈다(AGENTS.md 「머지는 PR 로 한다」).
- **사건 해석을 옮길 때의 위험.** Hermes 밖에서 사건 이름을 해석하는 자리는 `ChatRunEvents` 와 `ExecutionEventRecorder` 둘이다. 두 곳은 이름을 소문자로 바꿔 비교하지만, `ChatRunEvents` 의 끝 사건 판정만은 받은 글자 그대로 비교한다. Hermes 구현이 한 번에 소문자로 옮기면 이 판정이 대소문자를 가리지 않게 된다. Hermes 가 사건 이름을 소문자로 보내므로 실제 차이는 없고, 그 근거를 이름 표의 단위 테스트에 적는다. 모르는 이름은 「그 밖」 으로 넘겨 지금처럼 버려지게 한다. 끝 사건 넷(완료, 실패, 취소, 중단)을 하나라도 놓치면 turn 이 스트림 한도까지 기다리므로 계약 테스트가 넷을 모두 확인한다.
- **글 끼우기.** 값을 더하지 않으므로 `SteerService` 의 분기는 바뀌지 않는다. enum 을 받는 분기가 화살표 `switch` 문과 if 줄이라 새 값을 놓쳐도 컴파일러가 알리지 않는다. 그래서 새 값을 만들지 않는 쪽을 골랐다(DECISION5).
- **대상의 출처.** 저장된 기록으로 다시 부르는 자리를 `Agent.runtimeTarget()` 으로 바꾸면 에이전트의 profile 이 바뀐 뒤 다른 profile 로 가게 된다. 「대상을 만드는 두 길」 을 지킨다.
- **런타임을 고르지 못할 때.** `AgentRuntimes` 가 대상의 종류에 맞는 구현을 찾지 못하면 실행을 실패로 기록하는 지금의 오류 길(`ApiException`)을 탄다. PR1 에서는 생기지 않고, PR2 의 「새 런타임 전체를 끈 설정」(스펙 DECISION14)이 이 길을 쓴다.
- **배포 순서.** PR1 은 스키마와 Hermes 호출을 바꾸지 않아 순서 제약이 없다. 되돌리기는 PR 되돌리기 하나다. PR2 는 컬럼 둘을 기본값과 함께 더하므로 옛 버전의 애플리케이션이 새 스키마에서도 돈다. ACP 런타임은 설정으로 꺼 둔 채 배포되고 Hermes 실행은 바뀌지 않는다.
- **ACP 실행은 메모리에만 있다.** Control Plane 이 다시 뜨면 그때 돌던 실행은 재기동 복구가 실패로 기록한다. 런타임 프로세스는 Control Plane 의 자식이라 함께 끝난다. 다음 메시지는 세션을 다시 불러온다.
- **한도를 넘긴 실행.** 취소를 보낸 뒤 런타임의 답을 기다리지 않고 실패로 끝낸다. 런타임이 취소에 답하지 않아도 사용자 자리가 풀린다. 그 세션에 다음 prompt 를 보냈을 때 런타임이 거절하면 그 turn 이 실패로 기록된다.
- **런타임을 고치는 수정의 순서.** 관리자 경로는 접근 범위와 주인을 먼저 바꾸고 그 값으로 런타임 조건을 본다. 조건에 어긋나면 트랜잭션이 되돌려져 아무것도 바뀌지 않는다. 그래서 런타임을 건드리지 않는 수정도 새 런타임의 에이전트를 그룹에 공개하거나 다른 사용자에게 넘기지 못한다.
- **사용자 경로의 공개 범위 바꾸기.** 주인이 자기 에이전트를 그룹에 공개하는 경로(`AgentLifecycleService.changeVisibility`)도 Hermes 가 아닌 런타임의 에이전트를 거절한다. 새 런타임의 격리 단위는 주인의 것이라, 공개하면 다른 사용자의 실행이 주인의 프로세스와 디렉터리에서 돈다.
- **표준 오류와 로그.** 런타임의 표준 오류는 끝까지 읽고 끝부분(최대 20줄, 2KB)만 메모리에 든다. 프로세스가 끝나면 WARN(우리가 끝냈으면 INFO)에는 종료 코드와 표준 오류 줄 수만 남기고, 내용은 DEBUG 에만 남긴다. 프롬프트나 토큰이 적힐 수 있어서다. 운영에서 그 로거의 DEBUG 를 켜면 표준 오류의 내용이 로그로 나간다. JSON 이 아닌 표준 출력 줄은 길이만 남기고 버린다.
- **실패 로그.** 연결이 끝나거나 실행을 보내지 못하면 예외 메시지 대신 원인 사슬의 클래스, 첫 앱 프레임(파일:줄), 런타임이 답한 JSON-RPC 오류 코드를 남긴다(`AcpFailures`). ACP 오류의 메시지는 런타임이 쓴 글이라 로그에 넣지 않는다. `ApiException` 에 잇는 원인도 메시지를 뺀 사본(`AcpRedactedFailure`)이라 받는 쪽이 스택 트레이스를 찍어도 그 글이 나가지 않는다. 런타임이 출력을 닫아 연결이 끝나면 프로세스를 치워도 종료 기록은 「스스로 끝났다」 로 남는다. 런타임이 출력을 닫으면(EOF) 기다리던 요청 수를 INFO 로 남긴다.
- **PR 크기.** 옮기는 타입을 쓰는 운영 코드 파일이 `hermes` 밖에 26개이고 테스트 파일이 97개다(2026-11-21). 중립 port 와 옛 내부 경계가 함께 있을 수 있어 부르는 쪽을 나눠 옮길 수 있다. 운영 코드 변경 줄이 상한(`scripts/pr/pr-size.mjs`)에 닿으면 스스로 끝나는 호출자(추천 질문, 대화방 요약, 하위 에이전트 사용량 정리, 대화 삭제)와 구조 규칙을 다음 PR 로 미루고 코디네이터에게 알린다(사용자 결정 2026-11-21: 다섯 단계 안에서 넘으면 나눈다). 나눠도 다섯 단계의 순서는 그대로다.

## 검증 전략

| 요구 | 어디서 확인하는지 |
| --- | --- |
| REQ1 port 에 Hermes 이름이 없다 | 구조 테스트(ArchUnit) 셋. `runtime` 패키지가 `hermes` 를 기대지 않는다. `hermes` 밖의 운영 코드가 `HermesRunsClient`, `HermesRunEventStream`, 옛 실행 타입을 기대지 않는다(금지 대상은 이 타입들로 좁게 정한다. `hermes.infra` 의 다른 클래스를 쓰는 Hermes 전용 기능은 대상이 아니다). 층 순서 테스트에 `runtime` 을 더한다. 사건 이름이 port 에서 빠졌는지는 `RunEventKind` 타입과 이름 표의 단위 테스트가 확인한다 |
| mcp 가 실행을 직접 부르지 않는다 | rule-11(`MCP_DOES_NOT_CALL_HERMES`)이 막는 타입에 `runtime` 의 `AgentRuntime` 과 `AgentRuntimes` 를 더한다. 지금 규칙은 `hermes` 패키지의 `*Client` 만 막아, 옮기면 빈틈이 생긴다 |
| REQ1 Hermes 동작이 그대로다 | 통합 테스트의 가짜 구현(`StubHermesRunsClient`, 흉내 낸 `HermesRunEventStream`)은 `hermes` 안의 내부 경계를 그대로 대신하고, Hermes 어댑터는 실제 것을 쓴다. 가짜 구현은 Hermes 의 내부 타입(`HermesRunResult` 등)을 그대로 돌려주므로, 지금 테스트가 Hermes 사건 이름과 상태 문자열로 준비한 값이 어댑터의 옮기기를 거쳐 흐르고 「provider 계정이 막힘」 판정도 같은 길로 간다. 테스트에서 바뀌는 것은 옮긴 타입의 import, `RunEvent` 의 새 이름, 부르는 쪽 클래스를 직접 만드는 단위 테스트의 생성자 인자다. 단언하는 값은 고치지 않는다 |
| 저장되는 오류 코드가 그대로다 | Hermes 가 내는 끝 상태마다 `statusLabel` 과 `outcome` 을 확인하는 단위 테스트. 지금 실행 기록 테스트가 오류 코드 값을 단언하는 것도 그대로 통과한다 |
| REQ1 왕복 확인 | 배포 뒤 Hermes 대화 한 번(답 흐름, 도구 표시, 중지, 글 끼우기)을 돌린다. 절차는 운영 저장소가 갖는다 |
| port 계약 | `AgentRuntime` 계약 테스트 하나를 추상 테스트로 두고 Hermes 구현(가짜 HTTP 서버)에 돌린다. 항목은 끝 사건 넷, 「하지 못하는 구현이 내는 값」 열, 「scope 에 따라 가린 사건만 낸다」 다. PR2 의 ACP 구현이 같은 테스트를 상속한다 |
| REQ2 | 문서 검사(`doc-links`, `doc-files`)와 사람 읽기 |
| REQ3 | `AgentLifecycleServiceTest` 가 사용자 경로로 새 런타임의 에이전트를 그룹에 공개하지 못하는지 본다. `AgentAdminServiceTest` 가 관리자 자신과 평가 전용 사용자의 비공개 에이전트는 바뀌고, 다른 사용자의 에이전트, 그룹 공개 에이전트, 꺼 둔 런타임, 모르는 이름은 거절되며 값이 그대로인지 본다. `MEMBER` 역할은 관리자 경로의 `requireAdmin` 이 막는다(rule-82). 사용자 응답 타입에는 런타임 칸이 없다 |
| REQ4-REQ12 ACP 동작 | `AcpAgentRuntimeTest` 가 가짜 런타임(`FakeAcpAgent`, 실측한 프레임 모양으로 답한다)에 보낸 요청과 받은 결과를 본다. 지침 글이 그대로 든 입력, 런타임이 기동 중 답하지 않을 때의 실패, 같은 세션으로 잇기, 프로세스를 다시 띄운 뒤 불러오기와 잃었을 때의 표시, 취소, 검색 도구 사건, 권한 거절, 사진 세 경우, 두 사용자의 unit, 프로세스 종료와 다시 띄우기, 로그인 요구, 한도 초과다 |
| port 계약(ACP) | `AcpAgentRuntimeContractTest` 가 Hermes 구현과 같은 추상 테스트를 상속한다 |
| REQ4, REQ5, REQ12 대화에서 | `AcpRuntimeTurnTest`(통합)가 런타임이 ZeroClaw 인 에이전트의 대화 turn 이 답하고, 지침 단락이 첫 메시지 앞에 들어가고, 실행 기록에 런타임과 unit 과 모델이 남고, 다음 turn 이 같은 세션으로 가고, 세션을 잃으면 알림 줄이 남고, 프로세스가 죽으면 실패로 기록되며 Hermes 로 가지 않는지 본다 |
| REQ11 격리 단위 | `AgentRuntimeTargetTest` 가 주인이 다른 두 에이전트의 unit 이 다른지 본다 |
| REQ3 화면(PR3) | `AgentAdminServiceTest` 가 런타임 선택지가 수정 요청이 받아 주는 값과 같은지 본다. 관리자 응답과 사용자 응답의 칸은 `AgentProactiveCheckWritesAdminTest`, `AgentControllerLifecycleTest` 가 본다. 브라우저 테스트(`admin-area.spec.ts`)가 관리 절에서 ZeroClaw 로 바꾸면 안내가 보이고 사용자 응답에 런타임 이름 없이 `modelSelectable` 만 거짓이 되며 되돌리면 안내가 사라지는지, `model-choice.spec.ts` 가 그 값이 거짓이면 모델 단추가 없는지 본다 |
| 토큰 기록(PR3) | `AcpUsageLedgerTest` 가 ZeroClaw 0.9.0 의 기록 줄 모양으로 이 세션의 새 줄만 더하는지, 답의 사용량을 먼저 쓰는지, 파일이 없거나 자리가 없거나 모양이 다르거나 성공한 실행의 줄이 없으면 `READ_FAILED` 인지, 취소는 줄이 없어도 실패로 보지 않는지 본다. `AcpRuntimeTurnTest` 가 실행 줄의 `token_source` 를 본다 |
| port 경계(PR3) | rule-90(`ONLY_ACP_USES_ACP`). 대화 turn 의 세션 번호 바꾸기는 `continuesSession` 으로 옮겨 `AcpRuntimeTurnTest` 의 「Hermes 로 바꿨다가 되돌리면」 사례가 본다 |
| 가짜와 실제의 차이 | 가짜 런타임은 실측 기록을 보고 썼다. 실제 런타임과 맞는지는 배포 뒤 왕복 확인(「배포 조건」)이 본다 |

## 결정

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 중립 port 의 자리 | 새 최상위 패키지 `runtime`, 층 순서는 `crypto` 바로 위. 엔티티가 쓰는 타입은 `runtime.domain` | 작성자 | `hermes` 안에 두면 다른 런타임 구현이 `hermes` 를 기대게 된다. 가장 아래에 두어야 모든 기능이 부를 수 있다. domain 은 domain 만 쓴다는 층 규칙 |
| DECISION2 | 격리 단위를 넘기는 방법 | `RuntimeTarget` 값 하나. 새 실행은 지금 에이전트에서, 이미 보낸 실행은 저장된 기록에서 만든다 | 작성자 | 구현이 에이전트 줄을 직접 읽으면 `hermes` 가 `agent` 를 기대 층 순서가 뒤집힌다. 저장된 profile 로 다시 부르는 지금 동작(profile 이 바뀐 뒤의 복구와 삭제)을 지킨다. 「실행할 profile 은 요청자의 바인딩에서만 꺼낸다」 는 지금처럼 `Agent` 를 고르는 쪽이 지킨다 |
| DECISION3 | 사건 스트림 | port 에 넣는다 | 작성자 | 지금 application 이 `hermes.infra` 를 직접 부르는 것이 스펙 REQ1 과 어긋난다. ACP 는 사건이 연결 하나로 와서 「실행마다 스트림 열기」 를 구현이 감춰야 한다 |
| DECISION4 | 사건 종류와 끝난 상태 | 문자열 대신 enum 으로 두고 구현이 옮긴다. 저장하는 오류 코드 글자는 `statusLabel` 로 따로 넘긴다 | 작성자 | 해석 자리가 여럿이라 런타임마다 여러 곳을 고쳐야 한다. 오류 코드 값이 바뀌면 지난 실행 기록과 섞인다 |
| DECISION5 | 하지 못하는 동작 | 예외가 아니라 지금 있는 값으로 알린다(`REJECTED`, `NOT_FOUND`, null, 아무것도 하지 않음). 새 enum 값을 더하지 않는다 | 작성자 | 부르는 쪽에 런타임별 분기를 만들지 않는다. `SteerService` 는 새 값을 놓쳐도 컴파일되고, 놓치면 「끼우는 중」 표시가 남아 다음 turn 이 막힌다 |
| DECISION6 | 옛 port | application 이 보는 port 로는 남기지 않는다. `HermesRunsClient` 와 `HermesRunEventStream` 은 자기 명령·결과·사건 타입과 함께 `hermes` 안의 내부 경계로 남고 Hermes 어댑터만 부른다 | 작성자 | 통합 테스트가 이 둘을 가짜로 대신한다. 남겨야 어댑터의 이름 옮기기가 지금 테스트 경로에 들어가고 테스트 준비 코드를 다시 쓰지 않는다. `hermes` 밖에서 부르는 것은 구조 테스트가 막는다 |
| DECISION7 | 하위 에이전트 사용량 보정 | Hermes 전용으로 둔다 | 작성자 | 새 런타임은 하위 에이전트를 끈다(스펙 DECISION17). 중립으로 옮기면 쓰지 않을 추상화다 |
| DECISION8 | ACP 구현의 상세 설계 시점 | PR2 가 실제로 띄워 확인한 뒤 이 파일을 고친다 | 작성자 | 스펙 DECISION3 이 설계 단계의 확인을 요구한다. 구독 로그인이 필요한 확인이라 운영 절차와 함께 해야 한다 |
| DECISION9 | ACP 구현의 자리 | 새 최상위 패키지 `acp`, 층 순서는 `runtime` 바로 위. 런타임 종류마다 `AcpAgentRuntime` 을 상속한 빈 하나 | 작성자 | `runtime` 만 기대야 다른 구현과 얽히지 않는다. `AgentRuntimes` 가 종류마다 빈 하나를 고르므로, 런타임을 더하는 일이 enum 값과 작은 클래스 하나와 설정으로 끝난다. ADR 의 「두 번째 구현」 행과 같다 |
| DECISION10 | 런타임을 띄우는 방법 | 서버 설정의 명령을 unit 마다 자식 프로세스로 띄운다. 어디에 어떤 권한으로 띄우는지는 그 명령을 정하는 운영 저장소가 갖는다 | 작성자 | ACP 의 표준 연결이 표준 입출력이다. 명령을 설정으로 두면 런타임을 다른 격리 환경에서 띄우도록 바꿔도 코드가 그대로다 |
| DECISION11 | 지침을 넣는 방법 | 메시지 글 앞에 `[지침]` 단락으로 붙인다. 세션의 첫 메시지와 지침이 바뀐 메시지에만 붙인다 | 작성자 | ZeroClaw 는 `systemPrompt` 를 무시하고 ACP 표준에도 그 칸이 없다. 작업 공간 파일은 Control Plane 이 런타임 디렉터리에 써야 하고 실행마다 달라지는 요약 구역을 담지 못한다. 매번 붙이면 같은 지침이 세션 기록에 쌓여 토큰을 쓴다. Control Plane 이 다시 뜨면 한 번 더 붙는다 |
| DECISION12 | 세션 번호를 잇는 방법 | 결과의 세션 번호로 `acp:<번호>` 를 돌려주고 대화가 저장한다 | 작성자 | 새 테이블을 만들지 않는다(스펙 DECISION15). 지금도 대화는 끝난 실행이 돌려준 세션 번호를 저장한다. 머리를 붙여야 처음 여는 세션과 잃은 세션을 구분한다 |
| DECISION13 | 실행 한도 설정 | ACP 설정이 자기 칸을 갖고 설정 파일에서 Hermes 의 값을 가리킨다 | 작성자 | 「Hermes 실행과 같은 한도」(스펙 REQ12)를 지키면서 `acp` 가 `hermes` 를 기대지 않는다 |
| DECISION14 | ZeroClaw 실행의 모델과 토큰 | 토큰은 prompt 의 답에 사용량이 있으면 그 값을 쓴다. 없으면 ZeroClaw 구현이 실행이 끝날 때 비용 기록 파일에서 그 세션의 새 줄을 더해 토큰과 모델을 낸다(「토큰 기록」). 읽지 못하면 비우고 `READ_FAILED` 와 경고 로그를 남긴다 | 사용자 2026-11-30(2026-11-29 의 「운영 절차로 모은다」 를 바꿨다) | 스펙 DECISION23. 실행 기록 하나로 런타임별 토큰을 모은다. ACP 밖의 런타임 전용 코드라, 파일 모양을 아는 곳을 `ZeroclawCostLedger` 하나로 가두고 부르는 쪽은 중립 값만 받는다. 모양이 바뀌면 0 이 아니라 「읽지 못했다」 가 남는다 |
| DECISION15 | ZeroClaw 의 사진 입력 | 런타임마다 「사진을 `resource` 블록으로 보낸다」 설정을 둔다. 기본은 꺼짐이고 운영이 ZeroClaw 에서만 켠다. 켠 런타임은 이미지 입력을 알리지 않아도 사진을 받는 것으로 본다 | 사용자 2026-11-29 | 스펙 DECISION24. ZeroClaw 는 이미지 입력을 알리지 않지만 `resource` 로 넣으면 답한다. 비교가 목적이라 사진 문항도 세 런타임으로 돌릴 수 있어야 한다. 설정 값 하나라 런타임별 코드가 생기지 않는다. 버전이 바뀌어 이 모양이 막히면 사진이 무시된 답이 나올 수 있어 버전을 올릴 때 다시 잰다 |
| DECISION16 | PR2 가 붙이는 런타임 | ZeroClaw 하나. OpenClaw 는 PR3b 가 미측정 항목을 다시 잰 뒤 붙인다 | 사용자 2026-11-28 | 스펙 DECISION22. 재지 못한 동작으로 경계를 정할 수 없다 |
| DECISION17 | 런타임을 바꾸는 자리 | 관리자 에이전트 수정 요청에 런타임 이름 칸을 더한다. 비우면 그대로 둔다. 관리자 화면의 고르는 자리, 「Hermes 에서만 쓴다」 표시, 모델 고르기 숨기기는 PR3 이 더했다(「관리자 화면」) | 작성자 | PR2 의 운영 코드 변경이 상한에 닿았다(`scripts/pr/pr-size.mjs`). 화면이 없어도 관리자 API 로 바꿔 비교를 시작할 수 있다. 새 런타임을 쓰는 사람이 관리자뿐이다 |
| DECISION18 | 자동으로 거절한 권한 요청의 기록 | 그 도구 호출의 실패한 도구 끝 사건으로 남기고 내용에 거절했다고 적는다 | 작성자 | 실행 기록의 사건 종류를 늘리지 않는다. 화면과 실행 기록이 도구 사건을 이미 그린다 |
| DECISION19 | 관리 화면이 고를 수 있는 런타임 | 서버가 에이전트마다 `runtimeChoices` 로 준다. 계산은 수정 요청의 판정과 같은 `AgentRuntimeSetting` 이 한다 | 작성자 | 화면이 평가 사용자와 서버에서 켠 런타임을 알지 못한다. 판정을 한곳에 두어 화면이 고르게 한 값을 서버가 거절하지 않게 한다 |
| DECISION20 | 모델 고르기를 감추는 값 | 사용자 응답에 `modelSelectable` 불리언 하나를 더한다. 값은 런타임 종류의 성질(`RuntimeKind.takesModelChoice`)이다 | 작성자 | 사용자 응답에 런타임 이름을 넣지 않는다(스펙 REQ3). 부르는 쪽이 런타임 종류로 분기하지 않게 성질을 종류에 둔다 |
| DECISION21 | 토큰 출처를 두는 곳 | `agent_execution.token_source` 컬럼 하나. 엔티티에 매핑하지 않고 `ExecutionTokenSources` 의 전용 update 로 적는다 | 작성자 | 새 테이블을 만들지 않는다. 빈 토큰 칸의 까닭을 비교 표가 나눠야 한다. `AgentExecution` 과 그 저장소가 파일 길이 상한에 닿았다 |
| DECISION22 | 「Hermes 에서만 쓰여요」 안내의 모양 | 상세 맨 위에 한 상자로 둔다. 성격도 함께 적는다 | 작성자 | 성격은 Hermes 의 `SOUL.md` 라 새 런타임의 실행에 들어가지 않는다(「그대로 두는 Hermes 전용 자리」). 절마다 두면 연결 절이 주인에게만 보이는 등 자리가 들쭉날쭉하다. 설정을 막지 않는 것은 스펙 DECISION9 의 「지우지 않는다」 와 같다 |
| DECISION23 | 세션 번호를 바꿀지 정하는 곳 | port 의 `continuesSession`. 대화 turn 이 런타임 종류를 보지 않고 묻는다 | 사용자 2026-11-30(부르는 쪽이 구체 구현을 모르게 한다) | PR2 는 대화 turn 이 「Hermes 이고 `acp:` 번호면」 을 직접 봤다. 구현을 더할 때마다 부르는 쪽을 고치게 된다 |

## 결정 기록 연결

| 결정 | 종류 | ADR 또는 필요 없음의 이유 | 현재 규칙의 원본 |
| --- | --- | --- | --- |
| 스펙 DECISION3, DECISION8, DECISION10, DECISION16, DECISION17, DECISION22, DECISION23, 이 설계 DECISION1, DECISION9, DECISION10, DECISION14 | architecture | [ADR-20261121 / acp-runtime](../../adr/ADR-20261121-acp-runtime.md) | 스펙, 이 설계 |
| 이 설계 DECISION2-DECISION8, DECISION11-DECISION13, DECISION15-DECISION23 | 필요 없음 | 위 ADR 의 경계 안에서 기존 층 규칙을 따르는 내부 선택이다 | 이 설계 |
