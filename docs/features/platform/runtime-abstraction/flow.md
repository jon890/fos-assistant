# Agent Runtime 추상화의 흐름

대화 turn, 예약 작업, 위임 같은 부르는 쪽이 실행을 보낼 때, 에이전트의 런타임 칸으로 런타임 구현을 골라 Hermes 나 ACP 런타임으로 보낼 때까지의 흐름이다.

대조: 2026-12-08 (main d4d538a55)

기능의 핵심과 새 런타임을 더하는 법은 [README](README.md) 가, 마지막으로 구현한 변경의 요구와 결정은 [스펙](spec.md), port 규약과 ACP 구현은 [설계](design.md) 가 갖는다.
Hermes 로 간 실행이 그 뒤에 어떻게 기록되고 끝나는지는 [실행 기록과 한도](../../agent/execution/flow.md) 와 [Hermes 계약](../../../../hermes/docs/contract/runs-api.md) 이 갖는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  caller[부르는 쪽이 에이전트의 runtimeTarget 으로 실행을 만든다]:::cp
  session{그 런타임이 대화의 세션 번호를 이어 갈 수 있나}:::cp
  renew[새 세션 번호로 바꾼다]:::cp
  pick[AgentRuntimes 가 종류에 맞는 구현을 고른다]:::cp
  kind{agent.runtime}:::cp
  hermes[HermesAgentRuntime 이 Hermes 에 보낸다]:::hermes
  acpOn{ACP 런타임을 서버 설정으로 켰나}:::cp
  acp[AcpAgentRuntime 이 설정의 명령으로 띄운 런타임에 보낸다]:::future
  fail[구현이 없어 HERMES_RUN_FAILED 로 실패한다]:::cp

  caller --> session
  session -- 아니오 --> renew --> pick
  session -- 예 --> pick
  pick --> kind
  kind -- HERMES 기본값 --> hermes
  kind -- ACP --> acpOn
  acpOn -- 켬 --> acp
  acpOn -- 꺼짐 기본값 --> fail

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
  classDef future fill:#f3f4f6,stroke:#6b7280,stroke-dasharray: 4 3
```

색은 층이다. 초록은 Control Plane, 노랑은 Hermes 다. 회색 점선은 구현은 있지만 운영에서 쓰는 에이전트가 없는 자리다.

| 단계 | 맡는 층 | 자세한 절 |
| --- | --- | --- |
| 런타임 구현 고르기 | Control Plane | [실행 경계](#실행-경계) |
| 런타임 칸과 바꾸기 | Control Plane | [실행 경계](#실행-경계), [README](README.md#새-런타임을-더하는-법) |
| ACP 구현 | Control Plane | [설계](design.md) 의 "ACP 구현" |

## 멈춤과 실패

- 에이전트의 런타임 구현이 떠 있지 않으면 실행 실패와 같은 `HERMES_RUN_FAILED` 로 끝난다.
- 런타임을 바꾼 대화는 다음 turn 에서 새 세션으로 돈다(스펙 DECISION11).

## 실행 경계

실행 port 는 `runtime` 패키지의 중립 계약(`AgentRuntime`)이고 구현은 둘이다. Hermes 구현(`HermesAgentRuntime`)과 ACP 구현(`acp` 패키지의 `AcpAgentRuntime`, 종류 값 `ACP`)이다. ACP 구현은 어느 제품에도 묶이지 않고, 어느 런타임을 띄울지는 서버 설정의 명령이 정한다. 실행을 부르는 곳은 `AgentRuntimes` 로 대상의 런타임 구현을 골라 부르고, 런타임 종류로 분기하지 않는다(설계의 "port 규약").
에이전트마다 런타임 칸(`agent.runtime`)을 갖고 기본은 Hermes 다. 운영 에이전트는 모두 Hermes 이고 붙여 둔 다른 런타임은 없다(스펙 DECISION25). 관리자만 관리자 API 로 바꾸며, 관리자 자신이나 평가 전용 사용자가 주인인 비공개 에이전트만 바꿀 수 있다. ACP 런타임 전체는 서버 설정으로 켜고 기본은 꺼짐이다. 관리자 화면에는 런타임을 고르는 자리를 두지 않는다(설계 DECISION20).
