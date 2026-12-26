# 에이전트와 스킬

상태: 구현됨

covers: `backend/core/src/main/java/com/bifos/assistant/skill/`, `backend/core/src/main/java/com/bifos/assistant/agent/`, `web/src/components/agent/`, `web/src/app/agents/`, `web/packages/shared/src/lib/agent-api.ts`

사용자가 에이전트를 만들고 고치고, 에이전트가 다른 에이전트에게 일을 맡기고, 스킬을 붙여 쓰는 기능이다.
페르소나 본문과 도구 목록, 스킬 본문은 Hermes profile 과 스킬 공유 디렉터리가 갖고, Control Plane 은 읽고 쓰는 권한과 순서, 맡기기의 경계 검사, 맡긴 결과의 전달을 맡는다.
요구와 만들기, 맡기기, 결과 전달, 스킬의 실제 흐름은 [흐름 문서](flow.md) 가 그림과 함께 갖는다. 합의한 변경은 [스펙](spec.md), 구조는 [설계](design.md) 가 갖는다.

처음 볼 곳은 이렇다.

- 에이전트의 권한 판정과 profile 쓰기: `backend/core/src/main/java/com/bifos/assistant/agent/application/AgentService.java`, 만들기와 지우기는 `backend/core/src/main/java/com/bifos/assistant/agent/application/AgentLifecycleService.java`
- 맡기는 도구: `backend/core/src/main/java/com/bifos/assistant/mcp/tool/delegate/`
- 맡긴 결과로 부모 대화 깨우기: `backend/core/src/main/java/com/bifos/assistant/chat/nextturn/application/NextTurnDispatcher.java`, `backend/core/src/main/java/com/bifos/assistant/chat/nextturn/application/DelegationWakeService.java`
- 스킬 저장과 묶음 올리기: `backend/core/src/main/java/com/bifos/assistant/skill/`
- 화면: `web/src/components/agent/`, `web/src/app/agents/`
- 여러 기능을 거치는 여정은 [맡긴 일이 끝나기까지](../../../flows/delegated-work.md) 가 한 장으로 보인다.

## 정한 규칙

**올리는 스킬**

- **올리는 사람**: 에이전트를 관리하는 사람이 올리고 고치고 지운다. 승인 절차는 없다.
- **새 스킬의 설명은 60자까지**: Hermes 가 색인에 60자까지만 실어, 더 길면 모델이 언제 쓸 스킬인지 알지 못한다. 이미 올린 스킬을 고칠 때는 보지 않는다.
- **에이전트마다 개수 한도**: 새로 만들 때만 센다. 스킬이 많으면 입력이 커지고 모델이 잘못 고른다. 값은 설정 `assistant.skill.max-per-agent` 가 갖는다.
- **앞머리의 이름은 디렉터리 이름과 같아야 한다**: Hermes 목록이 앞머리의 이름을 쓰기 때문이다.
- **호출 이력**: 에이전트를 관리하는 사람은 스킬별 횟수와 마지막 시각만 본다. 누가 어느 대화에서 썼는지는 그 사용자만 본다. 가족의 대화가 다른 가족에게 드러나지 않게 하려는 것이다.

정한 날짜는 옮기기 전 기록에 없다. 저장하는 방식과 `skill_manage` 를 막는 까닭은 [ADR-034](../../../../backend/docs/adr/ADR-034-올린-스킬은-control-plane-이-버전-디렉터리에-쓰고-hermes-는-읽기만-한다.md)가 갖는다.

**화면에 보일 도구(2026-10-08)**

- **숨기기는 끄기가 아니다**: 관리자가 그룹의 도구 선택 목록에서 도구를 숨겨도 이미 켜진 도구는 계속 돈다. 숨길 때 함께 끄면 쓰던 에이전트의 동작이 말없이 바뀌기 때문이다.
- **기본값은 모두 보임**: 숨길 이름은 코드에 넣지 않고 관리자가 정한다. 설치마다 쓰는 도구가 다르기 때문이다.
- **일반 화면과 API**: 숨긴 도구를 보이지 않고, 그 이름을 켜거나 끄려는 요청은 거절한다. 관리자도 일반 화면에서는 같다.
- **다른 도구를 저장할 때**: 숨긴 도구의 켜짐을 그대로 지킨다. 보이지 않는 도구가 저장 한 번에 꺼지지 않게 한다.
- **관리자 화면**: 숨긴 도구도 배지와 함께 보이고 켜고 끌 수 있다. 등급 규칙은 그대로다.
- **켜진 에이전트 수**: 꺼진 에이전트도 설정이 남아 있으므로 센다. 하나라도 읽지 못하면 0으로 추정하지 않고 조회를 실패시킨다.
- **사라진 도구**: Hermes 목록에서 없어진 이름도 숨김을 풀 수 있게 관리자 목록에 남긴다.
- **연결 화면의 안내**: 셸 위험과 스킬 안내는 숨김과 상관없이 실제로 켜졌는지를 본다. 숨긴 셸의 위험을 놓치지 않게 한다.
