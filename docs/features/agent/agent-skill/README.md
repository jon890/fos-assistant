# 에이전트와 스킬

상태: 구현됨

covers: `backend/core/src/main/java/com/bifos/assistant/skill/`, `backend/core/src/main/java/com/bifos/assistant/agent/`, `web/src/components/agent/`, `web/src/app/agents/`, `web/packages/shared/src/lib/agent-api.ts`

사용자가 에이전트를 만들고 고치고, 에이전트가 다른 에이전트에게 일을 맡기고, 스킬을 붙여 쓰는 기능이다.
페르소나 본문과 도구 목록, 스킬 본문은 Hermes profile 과 스킬 공유 디렉터리가 갖고, Control Plane 은 읽고 쓰는 권한과 순서, 맡기기의 경계 검사, 맡긴 결과의 전달을 맡는다.
요구와 만들기, 맡기기, 결과 전달, 스킬의 실제 흐름은 [흐름 문서](flow.md) 가 그림과 함께 갖는다. 합의한 변경은 [스펙](spec.md), 구조는 [설계](design.md) 가 갖는다.

처음 볼 곳은 이렇다.

- 에이전트의 권한 판정과 profile 쓰기: `backend/core/src/main/java/com/bifos/assistant/agent/application/AgentService.java`, 만들기와 지우기는 `backend/core/src/main/java/com/bifos/assistant/agent/application/AgentLifecycleService.java`
- 맡기는 도구: `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpWorkTools.java`
- 맡긴 결과로 부모 대화 깨우기: `backend/core/src/main/java/com/bifos/assistant/chat/nextturn/application/NextTurnDispatcher.java`, `backend/core/src/main/java/com/bifos/assistant/chat/nextturn/application/DelegationWakeService.java`
- 스킬 저장과 묶음 올리기: `backend/core/src/main/java/com/bifos/assistant/skill/`
- 화면: `web/src/components/agent/`, `web/src/app/agents/`
- 여러 기능을 거치는 여정은 [맡긴 일이 끝나기까지](../../../flows/delegated-work.md) 가 한 장으로 보인다.
