## ADR-20261204 / agent-boundary: 무엇을 할지는 Hermes 가 정하고 Control Plane 은 경계만 갖는다

- **Date**: 2026-12-04
- **status**: `accepted`
- **decision-type**: `architecture`
- **부분 대체**: "Control Plane 은 workflow engine 이 되지 않는다" 는 [ADR-20261204 / subtask-scheduling](../../backend/docs/adr/ADR-20261204-subtask-scheduling.md) 이 부분 대체한다. 비서가 정한 하위 작업 목록과 앞뒤는 Control Plane 이 저장해 차례대로 시작한다. 무엇을 나누고 누구에게 맡길지는 그대로 Hermes 가 정한다.
- 이전 기록: [ADR-017](archive/ADR-017-무엇을-할지는-hermes-가-정하고-control-plane-은-경계만-갖는다.md). 다른 에이전트를 부르는 도구의 계약은 [ADR-20261204 / agent-delegate-tools](ADR-20261204-agent-delegate-tools.md) 가 갖는다.

### 결정

**Control Plane 은 에이전트가 무엇을 할 수 있는지를 정하고, Hermes 는 그 범위 안에서 무엇을 할지를 정한다.**

| 누가 | 무엇을 갖나 |
| --- | --- |
| Control Plane | 사용자 확인, 에이전트 접근 권한, Memory 접근 권한, credential 경계, 에이전트 목록, 실행 기록, 부모와 루트 관계, 사용량과 비용, 실행 사건과 화면 |
| Hermes | 추론, 도구 사용 판단, Task 분해, 자식 생성, 병렬 실행, 중간 결과 해석, 결과 종합 |

- Control Plane 은 workflow engine 이 되지 않는다. 흐름마다 Java 코드(`ResearchAndBuildFlow` 같은 Flow)를 더하지 않는다.
- 다른 전문 에이전트를 부르는 길은 Control Plane 이 MCP 도구로 연다. 부를지와 어느 에이전트를 부를지는 Hermes 가 정한다. Control Plane 은 프롬프트의 낱말로 에이전트를 고르지 않는다.
- 위임은 두 종류다. 같은 profile 안의 임시 일꾼은 Hermes 의 `delegate_task` 를 그대로 쓰고, profile 이 다른 에이전트는 Control Plane 을 거친다. profile 마다 SOUL, 스킬, 도구, 모델, credential 이 달라 Control Plane 을 거치지 않으면 경계가 무너진다.
- 다른 에이전트의 실행은 서버가 가진 바인딩에서 profile 을 꺼낸다. 모델 출력과 요청 본문은 profile 과 credential 을 정하지 못한다.
- 자식 실행은 부모의 Memory 문자열을 복사하지 않고 원래 요청자를 기준으로 Memory 를 다시 조립한다.

### 맥락

[ADR-016](../../backend/docs/adr/archive/ADR-016-다중-에이전트-조율은-control-plane이-맡는다.md) 은 Task 분해와 에이전트 선택, 병렬 실행을 Control Plane 이 맡기로 했다.
`ResearchAndBuildFlow` 로 자식 실행의 사용자, Memory 재조립, 실행 트리, 실행별 사용량이 동작하는 것은 확인했다.
그러나 흐름을 Java 로 더해 가면 Task 보드, 의존 그래프, 재시도처럼 Hermes 가 이미 가진 것을 다시 만들게 된다.
운영의 `agent.flow` 값이 모두 NULL 임을 확인한 뒤 2026-10-15 사용자 결정으로 `ResearchAndBuildFlow` 와 `agent.flow` 컬럼을 지웠다.

사용자가 입력창의 `@` 로 고른 에이전트에게 Control Plane 이 바로 맡기던 예외([ADR-20261112 / mention-delegation](archive/ADR-20261112-mention-delegation.md))는 [비서 중심 대화 스펙](../features/chat/assistant-hub/spec.md) 의 REQ6 이 없앴다. 지금은 예외가 없다.

### 대안 기각

- **Control Plane 이 Flow 를 계속 더한다**: 흐름마다 Java 코드가 늘고 새 조합마다 배포해야 한다. Hermes 가 추론으로 정할 것을 코드로 굳힌다.
- **Hermes Kanban 으로 옮긴다**: 오래 걸리고 재시도가 필요한 일에 맞는다. 대화 한 번의 조율과는 쓰임이 다르다. 그런 일이 실제로 필요해지면 다시 본다.
- **Control Plane 이 낱말로 에이전트를 고른다**: 규칙이 늘수록 맞지 않고 무엇을 골랐는지 설명하지 못한다.

### 결과

- 얻는 것: 새 에이전트 조합에 배포가 필요 없다. Hermes 의 위임 기능이 발전하면 그대로 쓴다. 다른 profile 호출이 top-level 실행이라 사용량이 실행마다 남는다.
- 감당할 것: 도구를 부르는 턴마다 프롬프트 하나만큼 비용이 든다. 맡길지를 모델이 정하므로 늘 맡긴다고 보장하지 못한다. `delegate_task` 의 자식 모델은 부모를 물려받지 않고 `delegation.provider` 와 `delegation.model` 이 정한다.
