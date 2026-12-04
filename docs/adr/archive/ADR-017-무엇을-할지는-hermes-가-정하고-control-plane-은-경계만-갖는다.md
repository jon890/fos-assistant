## ADR-017: 무엇을 할지는 Hermes 가 정하고 Control Plane 은 경계만 갖는다

- **status**: `superseded`
- Date: 2026-09-18
- [ADR-016](../../../backend/docs/adr/archive/ADR-016-다중-에이전트-조율은-control-plane이-맡는다.md) 의 조율 주체를 바꾼다.
  경계에 대한 결정은 그대로 둔다.
- **대체된 부분**: "Control Plane 은 workflow engine 이 되지 않는다" 는 [ADR-20261204 / subtask-scheduling](../../../backend/docs/adr/ADR-20261204-subtask-scheduling.md) 이 부분 대체한다. 비서가 정한 하위 작업 목록과 앞뒤는 Control Plane 이 저장해 차례대로 시작한다. 무엇을 나누고 누구에게 맡길지는 그대로 Hermes 가 정한다.
- **대체된 부분**: 결과를 모델이 `agent_status` 로 다시 묻는다는 부분은 [ADR-040](../../../backend/docs/adr/ADR-040-위임-결과는-control-plane-이-부모-대화의-다음-turn-을-열어-전한다.md) 이 대체했다. 끝난 결과는 Control Plane 이 부모 대화의 다음 turn 을 열어 전한다.
- **대체된 부분**: "도구 넷과 한도" 의 "요청자는 MCP 토큰이" 는 [ADR-032](../../../backend/docs/adr/ADR-032-mcp-토큰은-profile-을-증명하고-실제-사용자는-부모-실행에서-정한다.md) 이 대체했다. 요청자는 서명한 루트 session 으로 찾은 부모 실행의 사용자다.
- **대체된 부분**: "`agent_delegate` 는 기다리지 않는다" 는 대화 turn 의 루트가 바로 맡긴 위임에서 [ADR-20261121 / delegate-wait](../../../backend/docs/adr/ADR-20261121-delegate-wait.md) 가 대체했다. 루트가 맡긴 일은 도구 호출 안에서 결과를 기다린다. 손자 위임과 상한을 넘긴 결과는 이 결정과 ADR-040 그대로다.
- **예외**: 사용자가 대화 중 입력창의 `@` 로 고른 에이전트에게는 Control Plane 이 모델 판단 없이 바로 맡긴다. [ADR-20261112 / mention-delegation](ADR-20261112-mention-delegation.md) 이 갖는다.
- **대체된 부분**: 위 `@` 예외는 [비서 중심 대화 스펙](../../features/chat/assistant-hub/spec.md) 의 REQ6 이 없앴다(2026-11-23). 그 예외를 정한 mention-delegation 은 2026-12-02 에 보관으로 옮겼다.
- 2026-09-20 에 실측으로 이 문서의 `agent_delegate` 모양을 고쳤다.
  기다리는 도구에서 번호를 돌려주는 도구로 바꾼 것이다.
  같은 측정에서 ADR-016 의 사실 둘이 이 버전에서 틀린 것도 드러났다.
  자세한 것은 [`hermes/docs/contract/INDEX.md`](../../../hermes/docs/contract/INDEX.md) 가 갖는다.
- 2026-09-30 에 「도구 넷과 한도」 의 `agent_status` 범위를 실행 트리에서 같은 대화로 넓혔다.
- **대체된 부분**: 운영의 `agent.flow` 값이 모두 NULL임을 확인한 뒤 2026-10-15 사용자가 `ResearchAndBuildFlow` 참조 구현과 `agent.flow` 설정 삭제를 결정했다.
  기존의 운영 왕복과 동등 E2E를 확인한 뒤 삭제한다는 조건은 이 결정으로 대체한다.
  이 문서가 정한 Hermes 주도 위임은 유지한다. 기존 운영 Hermes 왕복과 같은 E2E 경로를 이번 작업에서
  다시 확인했다는 뜻은 아니다.

**전체 대체** (2026-12-04). 현행 결정은 아래에서 확인한다.

- [ADR-20261204 / agent-boundary](../ADR-20261204-agent-boundary.md) — Hermes 가 무엇을 할지 정하고 Control Plane 은 경계만 갖는다
- [ADR-20261204 / agent-delegate-tools](../ADR-20261204-agent-delegate-tools.md) — 다른 에이전트를 부르는 `agent_*` 도구 넷과 한도

이하 본문은 당시 결정과 그 근거를 보존한 기록이다.

### 결정

**Control Plane 은 에이전트가 무엇을 할 수 있는지를 정하고,
Hermes 는 그 범위 안에서 무엇을 할지를 정한다.**

| 누가 | 무엇을 갖나 |
| --- | --- |
| Control Plane | 사용자 확인, 에이전트 접근 권한, Memory 접근 권한, credential 경계, 에이전트 목록, 실행 기록, 부모와 루트 관계, 사용량과 비용, 실행 사건과 화면 |
| Hermes | 추론, 도구 사용 판단, Task 분해, 자식 생성, 병렬 실행, 중간 결과 해석, 결과 종합 |

**Control Plane 은 workflow engine 이 되지 않는다.**

다른 전문 에이전트를 부르는 것은 Control Plane 이 MCP 도구로 연다.
그 도구를 부를지 말지와 어느 에이전트를 부를지는 **Hermes 가 정한다.**

### 맥락

ADR-016 은 Task 분해와 에이전트 선택과 병렬 실행을 Control Plane 이 맡기로 했다.
그 결정으로 `ResearchAndBuildFlow` 하나를 만들어 기반이 서는 것을 확인했다.

| 확인한 것 | |
| --- | --- |
| 자식 실행이 부모와 같은 사용자의 것으로 남는다 | 확인 |
| 자식마다 Memory 를 다시 조립한다 | 확인 |
| 부모와 자식이 한 트리로 그려진다 | 확인 |
| 실행마다 사용량이 따로 기록된다 | 확인 |

**그 실험은 성공했고, 그것을 넓히는 것이 문제다.**

`CareerFlow` 와 `TravelFlow` 와 `InterviewFlow` 를 Java 코드로 더하기 시작하면
이 저장소가 workflow engine 이 된다.
Task 보드와 의존 그래프와 재시도를 만들게 되고,
그것은 Hermes 가 이미 갖고 발전시키는 것을 다시 만드는 일이다.

ADR-016 자신이 그 대가를 적어 두었다.

> Kanban이 이미 가진 Task 보드, scheduler와 재시도를 Control Plane에 새로 만들어야 한다.

### 두 종류의 위임을 나눈다

| 무엇 | 언제 | 누가 만드나 |
| --- | --- | --- |
| `delegate_task` | 같은 전문 에이전트 안에서 임시 일꾼이 필요할 때 | Hermes 가 자기 안에서 |
| `agent_delegate` | 다른 전문 에이전트를 불러야 할 때 | Control Plane 을 거쳐 |

앞은 Hermes 의 기능을 그대로 쓴다.
조사와 검토처럼 오래 남을 필요가 없는 자식이 여기 해당한다.

뒤는 profile 이 달라진다.
profile 마다 SOUL 과 스킬과 도구와 모델과 provider 와 credential 이 다르므로
**Control Plane 을 거치지 않으면 경계가 무너진다.**

### `agent_delegate` 가 하는 것

**Control Plane 은 어느 에이전트를 부를지 판단하지 않는다.**
프롬프트를 보고 낱말로 고르는 규칙을 두지 않는다.

Hermes Chief 가 `agent_code` 와 목표를 정해 부르고,
Control Plane 은 아래만 검사한다.

- 그 에이전트가 있는가
- 지금 요청자가 그것을 쓸 수 있는가
- credential 경계가 맞는가
- 동시 실행 한도 안인가
- Memory 접근 범위가 맞는가

그 뒤 **서버가 가진 바인딩에서** profile 을 꺼낸다.
모델의 출력과 요청 본문이 profile 이나 credential 을 정하지 못한다.
이 규칙은 ADR-016 에서 그대로 가져온다.

자식 실행은 부모의 Memory 문자열을 복사하지 않는다.
**원래 요청자를 기준으로 Memory 를 다시 조립한다.**

### 이 경로는 이미 돌고 있다

Control Plane 이 Hermes 에 MCP 도구를 여는 길은 새로 만드는 것이 아니다.
`memory_read` 가 그 경로이고 실제로 도는 것을 확인했다.
`agent_delegate` 는 같은 자리에 도구를 하나 더 두는 것이다.

profile 의 도구 허용 목록도 그 모양으로 이미 바뀌어 있다.

### `agent_delegate` 는 기다리지 않는다

**실행이 끝날 때까지 도구가 기다리게 만들지 않는다.** 실측으로 정했다.

도구 호출에 제한 시간이 있고 그 값은 우리가 정한다. 기본이 300초다.
**그러나 얼마로 두든 그보다 오래 걸리는 실행이 나오면 끊긴다.**
120초로 두고 실행을 기다리게 했더니 도구가 그 시간에 걸려 끊겼고,
**끊긴 뒤에도 아래 실행들은 완료까지 계속 돌았다.**
부른 쪽은 그 뒤 과부하로 실패했다.

그래서 이 모양으로 둔다.

| 도구 | 하는 일 |
| --- | --- |
| `agent_delegate` | 실행을 만들고 **번호를 바로 돌려준다** |
| `agent_status` | 그 번호로 진행과 결과를 묻는다 |
| `agent_stop` | 그 번호로 멈춘다 |

Chief 가 번호를 받아 두고 다른 일을 하다가 다시 묻는다.
기다리는 것은 모델이 정하는 일이지 도구가 붙잡는 일이 아니다.

`stop` 은 그 실행만 멈춘다. **그 실행이 만든 아래 실행은 멈추지 않는다.**
실측으로 확인했다. 아래까지 멈추려면 Control Plane 이 트리를 훑어 하나씩 멈춰야 한다.

### 부모와 잇는 값은 우리가 만든다

**MCP 호출에는 어느 실행이 불렀는지가 없다.**
도구가 받는 것은 우리가 준 `Authorization` 헤더와 규약 헤더뿐이고,
요청의 `_meta` 는 비어 있었다.

도구가 아는 것은 **어느 profile 이 불렀는지**까지다.
그 profile 로 지금 도는 실행이 여럿이면 어느 것인지 가릴 수 없다.

그래서 부모를 잇는 값을 Control Plane 이 따로 만들어야 한다.
그 방법은 [ADR-031](../../../backend/docs/adr/ADR-031-mcp-호출의-부모-실행은-profile-플러그인이-서명한-루트-session-으로-찾는다.md) 이 정했다(2026-09-29).
profile 플러그인의 hook 이 루트 session 과 `tool_call_id` 를 도구 인자에 넣고 MCP 토큰으로 서명하며, 서버는 그 루트 session 을 가진 도는 실행을 부모로 쓴다.

### 도구 넷과 한도 (2026-09-29)

| 도구 | 받는 것 | 돌려주는 것 |
| --- | --- | --- |
| `agent_list` | 없음 | 요청자가 쓸 수 있고 켜진 에이전트의 `code` 와 이름. 비어 있지 않으면 한 줄 소개와 할 수 있는 일도 싣는다([ADR-20261110 / agent-introduction](../ADR-20261110-agent-introduction.md)) |
| `agent_delegate` | `agent_code`, `task` | 새 실행 번호와 `RUNNING`. 제출까지만 기다린다 |
| `agent_status` | `execution_id` | `RUNNING`, `SUCCEEDED` 와 답, `FAILED` 와 오류 코드, `CANCELLED` 와 멈춘 자리까지의 답(있을 때만) |
| `agent_stop` | `execution_id` | 그 실행의 상태. 이미 끝났으면 끝난 상태를 그대로 준다. 짧게 기다려도 `CANCELLED` 가 적히지 않으면 `RUNNING` 을 주고, 중지를 실제로 요청했으면 `stop_requested: true` 를 더한다 |

- profile, 사용자, 부모와 루트 번호를 인자로 받지 않는다. 요청자는 서명한 루트 session 으로 찾은 부모 실행의 사용자이고, 부모도 그 실행이다([ADR-032](../../../backend/docs/adr/ADR-032-mcp-토큰은-profile-을-증명하고-실제-사용자는-부모-실행에서-정한다.md))
- 깊이는 실행 트리의 `parent_execution_id` 로 센다. 사용자가 부른 실행이 0 이고 기본 한도는 2 다
- 한 루트 실행 아래에서 동시에 도는 위임 자식은 기본 4 개다. 둘 다 설정값이다
- 남의 실행과 없는 실행, 물을 수 있는 범위 밖의 실행은 같은 응답을 받는다
- `agent_status` 가 물을 수 있는 범위는 부르는 쪽 origin 실행의 **대화**다. origin 실행에 대화가 없으면 그 실행 트리다(2026-09-30).
  처음에는 트리로 정했는데, 대화의 turn 마다 루트 실행이 새로 생겨 앞 turn 에서 맡긴 실행을 다음 turn 에서 물으면 찾지 못한다.
  기다리지 않는 위임은 결과를 뒤 turn 에서 가져오는 것이 기본이라 대화로 넓혔다. 다른 대화의 실행은 같은 사용자의 것이어도 찾지 못한다
- Chief 안의 `delegate_task` 하위 에이전트도 부를 수 있다. 같은 대화의 실행에 이어진다
- `agent_stop` 은 그 실행만 멈춘다. 그 아래까지 멈추는 것은 뒤로 미룬다

### 재귀는 우리가 막는다

**Hermes 에 그것을 막는 자리가 없다.**
도구 안에서 다시 실행을 부르게 했더니 깊이 넷까지 갔고 Hermes 는 개입하지 않았다.

`root_execution_id` 가 만드는 트리의 깊이로 Control Plane 이 막는다.

### 거절한 대안

- **Control Plane 이 Flow 를 계속 더한다.**
  흐름마다 Java 코드가 늘고, 새 조합을 쓰려면 배포해야 한다.
  Hermes 가 추론으로 정할 수 있는 것을 코드로 굳히는 것이다.
- **Hermes Kanban 으로 옮긴다.**
  Kanban 은 오래 걸리고 재시도가 필요하고 프로세스가 죽어도 남아야 하는 일에 맞는다.
  대화 한 번의 조율과는 쓰임이 다르다.
  **지금 우선순위가 아니다.** 그런 일이 실제로 필요해질 때 다시 본다.
- **Control Plane 이 낱말로 에이전트를 고른다.**
  규칙이 늘수록 맞지 않고, 무엇을 골랐는지 설명하지 못한다.
  Hermes 가 에이전트 목록과 설명을 보고 고르는 편이 낫다.

### 결과

얻는 것

- 새 에이전트 조합을 만드는 데 배포가 필요 없다. Chief 가 그때그때 정한다
- Hermes 가 delegation 을 발전시키면 그것이 그대로 우리 것이 된다
- 경계는 ADR-016 이 세운 자리에 그대로 있다
- 다른 profile 호출이 top-level 실행이므로 사용량이 실행마다 남는다

감당할 것

- **도구 호출은 비싸다.** 도구를 부르는 턴 하나가 그 시점 프롬프트 하나만큼 든다.
  Chief 가 여러 번 부르면 그만큼 곱이 쌓인다
- **재귀를 막아야 한다.** 부른 에이전트가 다시 부를 수 있고 Hermes 는 막지 않는다
- **동시 실행 한도를 함께 쓴다.** 한 턴이 자리를 여럿 차지한다
- **진행을 묻는 것을 모델이 잊으면 결과가 버려진다.**
  기다리지 않는 대신 다시 묻는 책임이 모델에게 간다.
  화면이 그 실행을 보여야 사람이 알아챌 수 있다
- **`delegate_task` 가 자식 모델을 따로 정한다.**
  부모의 것을 물려받지 않고 `delegation.provider` 와 `delegation.model` 이 정한다.
  비워 두면 별도 기본값으로 떨어진다. 부모가 무엇이든 자식은 그 값으로 돈다

### `ResearchAndBuildFlow` 의 자리

`ResearchAndBuildFlow` 는 기반을 확인한 참조 구현이었다.
운영의 `agent.flow` 값이 모두 NULL임을 확인한 뒤 2026-10-15 사용자 결정으로 `agent.flow` 칸과 함께 삭제한다.
이 삭제는 위임 경로의 운영 Hermes 왕복이나 동등 E2E 검증을 이번 작업에서 완료했다는 뜻이 아니다.

새 흐름을 Java 로 더하지 않는다.
