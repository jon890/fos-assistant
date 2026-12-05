## ADR-20261204 / agent-delegate-tools: 다른 에이전트는 Control Plane MCP 의 `agent_*` 도구 넷으로 부르고 한도는 Control Plane 이 센다

- **Date**: 2026-12-04
- **status**: `accepted`
- **decision-type**: `architecture`
- 이전 기록: [ADR-017](archive/ADR-017-무엇을-할지는-hermes-가-정하고-control-plane-은-경계만-갖는다.md) 의 `agent_delegate` 계약, 도구 넷과 한도, 재귀 차단 절. 역할 분담은 [ADR-20261204 / agent-boundary](ADR-20261204-agent-boundary.md) 가 갖는다.
- **개정(2026-12-05)**: 사람이 있는 대화의 맡김은 일(하위 작업 묶음)을 만든다. 도구 `agent_delegate_steps`(하위 작업 목록, `work_id`, `replaces`)를 더하고, `agent_status` 는 `work_id` 나 인자 없이(열린 일 목록), `agent_stop` 은 `subtask_id` 로도 부른다. 하위 작업 실행 안과 사람 없는 실행의 맡김은 아래 표 그대로다. 도구와 인자는 [큰 작업 카드 설계](../features/agent/multi-task-card/design.md) 의 "맡기는 도구" 가 갖는다
- 함께 읽을 결정: 부모 실행 찾기는 [ADR-031](../../backend/docs/adr/ADR-031-mcp-호출의-부모-실행은-profile-플러그인이-서명한-루트-session-으로-찾는다.md), 요청자는 [ADR-032](../../backend/docs/adr/ADR-032-mcp-토큰은-profile-을-증명하고-실제-사용자는-부모-실행에서-정한다.md), 결과 전달은 [ADR-040](../../backend/docs/adr/ADR-040-위임-결과는-control-plane-이-부모-대화의-다음-turn-을-열어-전한다.md), 대화 turn 의 기다림은 [ADR-20261121 / delegate-wait](../../backend/docs/adr/ADR-20261121-delegate-wait.md) 가 갖는다.

### 결정

| 도구 | 받는 것 | 돌려주는 것 |
| --- | --- | --- |
| `agent_list` | 없음 | 요청자가 쓸 수 있고 켜진 에이전트의 `code` 와 이름. 비어 있지 않으면 한 줄 소개와 할 수 있는 일([ADR-20261110 / agent-introduction](ADR-20261110-agent-introduction.md)) |
| `agent_delegate` | `agent_code`, `task`, 선택 `with_user_message`(사용자가 보낸 글의 원문을 첨부로 넘긴다) | 새 실행 번호와 상태. 대화 turn 의 루트가 맡기면 delegate-wait 의 상한까지 결과를 기다리고, 그 밖에는 Hermes 제출까지만 기다린다 |
| `agent_status` | `execution_id`, 선택 `wait_seconds` | `RUNNING`, `SUCCEEDED` 와 답, `FAILED` 와 오류 코드, `CANCELLED` 와 멈춘 자리까지의 답(있을 때만) |
| `agent_stop` | `execution_id` | 그 실행의 상태. 이미 끝났으면 끝난 상태. 짧게 기다려도 `CANCELLED` 가 적히지 않으면 `RUNNING` 과 `stop_requested: true` |

- 도구는 profile, 사용자, 부모와 루트 번호를 인자로 받지 않는다. 요청자와 부모는 서명한 루트 session 으로 찾은 실행에서 정한다(ADR-031, ADR-032).
- Control Plane 은 에이전트가 있는지, 요청자가 쓸 수 있는지, credential 경계, 동시 실행 한도, Memory 범위만 검사한다.
- 깊이는 `parent_execution_id` 로 센다. 사용자가 부른 실행이 0 이다. 깊이 상한, 한 루트 아래 동시 위임 수, 서버 전체 동시 위임 수는 `DelegationProperties` 의 설정값이다. Hermes 는 재귀를 막지 않으므로 Control Plane 이 막는다.
- `agent_status` 가 물을 수 있는 범위는 부르는 쪽 origin 실행의 대화다. 대화가 없으면 그 실행 트리다. 남의 실행, 없는 실행, 범위 밖의 실행은 같은 응답을 받는다.
- `agent_stop` 은 그 실행만 멈춘다. 그 실행이 다시 맡긴 아래 실행까지 멈추는 것은 도구가 하지 않는다.
- 사용자가 대화 turn 을 중지하면 그 turn 이 도는 동안 맡긴 자식도 함께 멈춘다. turn 이 끝난 뒤의 자식은 `agent_stop` 으로만 멈춘다. 흐름은 [에이전트 스킬](../features/agent/agent-skill/README.md) 이 갖는다.
- 끝난 결과를 부모가 도구로 받지 못했으면 ADR-040 대로 Control Plane 이 부모 대화의 다음 turn 을 열어 전한다.

### 맥락

MCP 도구 호출에는 제한 시간이 있다(Hermes 기본 300초). 2026-09-20 실측에서 실행이 끝날 때까지 붙잡는 도구는 그 시간에 끊겼고, 끊긴 뒤에도 아래 실행은 끝까지 돌았다. 그래서 위임은 실행 번호를 돌려주는 도구가 기본이고, 기다림은 상한을 Control Plane 이 정한 경우(delegate-wait, `wait_seconds`)에만 둔다.
MCP 호출에는 어느 실행이 불렀는지가 없고 도구가 아는 것은 profile 까지다. 부모를 찾는 값은 profile 플러그인이 서명한다(ADR-031).
`agent_status` 의 범위를 처음에 실행 트리로 정했다가 2026-09-30 대화로 넓혔다. turn 마다 루트 실행이 새로 생겨 앞 turn 의 위임을 다음 turn 에서 찾지 못했다.

### 대안 기각

- **도구가 실행이 끝날 때까지 기다린다**: 어떤 제한 시간을 두어도 그보다 긴 실행에서 끊긴다.
- **모델이 profile 이나 사용자를 인자로 준다**: 모델 출력이 경계를 정하게 된다.
- **`agent_stop` 이 아래 실행까지 멈춘다**: 트리를 훑어 하나씩 멈추는 경로가 따로 필요하다. 지금은 필요해지면 정한다.

### 결과

- 얻는 것: 모델이 맡길 곳을 고르고, 경계와 한도는 서버가 강제한다.
- 감당할 것: 도구를 부를 때마다 LLM 호출 비용이 든다. 한 턴이 동시 실행 자리를 여럿 차지한다.
- 확인 방법: `AgentDelegationServiceTest`, `AgentDelegationServiceRaceTest`, `McpAgentToolsTest`, `test/e2e/scenarios/delegation.ts`.
