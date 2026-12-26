# 에이전트와 스킬

상태: 구현됨

covers: `backend/core/src/main/java/com/bifos/assistant/skill/`, `backend/core/src/main/java/com/bifos/assistant/agent/`, `web/src/components/agent/`, `web/src/app/agents/`, `web/packages/shared/src/lib/agent-api.ts`

사용자가 에이전트를 만들고 고치고, 에이전트가 다른 에이전트에게 일을 맡기고, 스킬을 붙여 쓰는 기능이다.
페르소나 본문과 도구 목록, 스킬 본문은 Hermes profile 과 스킬 공유 디렉터리가 갖고, Control Plane 은 읽고 쓰는 권한과 순서, 맡기기의 경계 검사, 맡긴 결과의 전달을 맡는다.
요구와 만들기, 맡기기, 결과 전달, 스킬의 실제 흐름은 [흐름 문서](flow.md) 가 그림과 함께 갖는다. 합의한 변경은 [스펙](spec.md), 구조는 [설계](design.md) 가 갖는다.

## 정한 규칙

- **만들기**: 모든 사용자가 화면에서 승인 없이 에이전트를 만들고 고친다. 가족끼리 승인 절차를 두면 쓰는 속도만 늦어진다(2026-09-29 사용자 결정).
- **공개와 주인은 따로다**: 그룹에 공개해도 만든 사람이 주인으로 남아 성격, 도구, 스킬을 계속 고친다. 공개하는 순간 만든 사람이 자기 에이전트를 못 고치면 안 되기 때문이다. `ADMIN` 은 모든 에이전트를 관리한다(2026-09-29 사용자 결정).
- **공개를 막는 경우**: 연결이 붙은 에이전트와, 그룹에서 켤 수 없는 도구가 켜진 에이전트는 공개하지 못한다. 남이 주인의 계정과 파일에 닿지 않게 한다([ADR-20261204 / connector-binding](../../../../connectors/docs/adr/ADR-20261204-connector-binding.md), [ADR-20261203 / open-tool-tiers](../../../adr/ADR-20261203-open-tool-tiers.md)).
- **공개한 에이전트의 글**: 성격과 스킬은 다른 가족의 대화에서 모델에게 주는 지시가 된다. 가족이라는 신뢰 안에서 받아들이고, 기억과 대화는 서로 보이지 않게 한다(2026-09-29).
- **주인은 바꾸지 못한다**: 관리자도 바꾸지 못한다. 바꾸면 실행 공간과 연결마다 예외가 생겨 너무 복잡해진다(2026-12-05 사용자 결정). 사용자를 정리할 때 그룹 공개 에이전트를 관리자에게 넘기는 것만 예외다.
- **주인이 없는 에이전트**: 운영에서 주인 없이 등록한 그룹 공개 에이전트는 `ADMIN` 만 관리한다. 비공개로 바꾸면 바꾼 `ADMIN` 이 주인이 된다(2026-09-29).
- **개수**: 사용자마다 만들 수 있는 수에 상한을 두고 `ADMIN` 은 세지 않는다. 에이전트마다 Hermes 의 profile 과 디스크를 쓴다(2026-09-29). 값은 `application.yml` 의 `assistant.agents.max-per-user` 다.
- **AI 계정**: 새 에이전트는 가족이 함께 쓰는 계정으로 돈다. 만든 사람의 계정으로 돌리면 공개했을 때 다른 가족의 사용도 그 사람의 구독에서 나간다(2026-09-29).
- **지우기**: Control Plane 이 만든 profile 만 함께 지우고, 운영에서 만든 profile 은 남긴다(2026-09-29). 지난 대화는 계속 읽을 수 있다. 데이터베이스 정리는 [ADR-20261009 / agent-purge](../../../../backend/docs/adr/ADR-20261009-agent-purge.md) 가 갖는다.
- **일의 성격을 나누는 단위는 에이전트다**: 공부, 집안일처럼 규칙이 다르면 에이전트를 나눈다. 대화를 담는 별도의 작업 영역은 만들었다가 한 번도 쓰이지 않아 지웠다(2026-09-17).
- **공개 범위**: 관리자가 운영 profile 을 등록할 때는 꼭 고른다. 사용자가 만들 때 고르지 않으면 비공개다. 모르는 사이 남에게 보이지 않게 한다(2026-09-17).
- **추천 질문은 모델이 만든다**: 사람이 적지 않는다. 같은 에이전트로도 사용자마다 하는 일이 다르고, 사람이 적은 질문은 고치지 않으면 낡는다(2026-09-29).
- **그 사용자의 대화만 읽는다**: 최근 대화의 첫 질문들로 만든다. 여럿이 쓰는 에이전트에서도 다른 사용자의 대화가 섞이지 않는다(2026-09-29).
- **대화가 없으면 에이전트를 본다**: 성격과 켜진 도구, 스킬로 할 수 있는 일을 추천한다(2026-09-29).
- **저장하지 않는다**: 서버 메모리에만 둔다. 다시 만들 수 있는 값이라 서버가 다시 뜨면 비었다가 채워진다(2026-09-29).
- **하루가 지난 뒤에만 새로 만든다**: 대화가 끝날 때마다 만들면 사용량이 대화 수만큼 는다. 간격은 `StarterProperties` 가 갖는다(2026-09-29).
- **화면을 기다리게 하지 않는다**: 뒤에서 만들고, 실패하면 앞의 추천을 그대로 둔다(2026-09-29).
- **만드는 비용도 사용량에 남는다**: 추천을 만드는 실행도 모델을 부른다(2026-09-29).

## 처음 볼 곳

- 에이전트의 권한 판정과 profile 쓰기: `backend/core/src/main/java/com/bifos/assistant/agent/application/AgentService.java`, 만들기와 지우기는 `backend/core/src/main/java/com/bifos/assistant/agent/application/AgentLifecycleService.java`
- 맡기는 도구: `backend/core/src/main/java/com/bifos/assistant/mcp/tool/delegate/`
- 맡긴 결과로 부모 대화 깨우기: `backend/core/src/main/java/com/bifos/assistant/chat/nextturn/application/NextTurnDispatcher.java`, `backend/core/src/main/java/com/bifos/assistant/chat/nextturn/application/DelegationWakeService.java`
- 스킬 저장과 묶음 올리기: `backend/core/src/main/java/com/bifos/assistant/skill/`
- 화면: `web/src/components/agent/`, `web/src/app/agents/`
- 여러 기능을 거치는 여정은 [맡긴 일이 끝나기까지](../../../flows/delegated-work.md) 가 한 장으로 보인다.
