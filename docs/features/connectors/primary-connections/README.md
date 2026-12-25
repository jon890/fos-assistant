# 연결한 서비스를 기본 비서가 직접 쓰기

상태: 일부 구현

서비스를 연결하면 새 에이전트 없이 기본 비서에 붙어, 비서가 그 도구로 직접 일하는 기능이다. 커리어처럼 자기 작업 공간에서 스킬을 돌리는 독립 기능만 별도 에이전트를 둔다.
요구와 결정은 [스펙](spec.md), 구조와 옮기는 방법은 [설계](design.md) 가 갖는다. 붙이기의 실제 차례와 다시 붙이기는 [플러그인 연결 흐름](../connector/flow.md#연결-뒤-붙이기) 이 갖는다.

covers: `backend/core/src/main/java/com/bifos/assistant/connector/connection/application/ConnectionAttachments.java`, `backend/core/src/main/java/com/bifos/assistant/connector/connection/application/SpecialistAgentCreator.java`

처음 볼 곳은 이렇다.

- 어디에 붙일지와 다시 붙이기: `ConnectionAttachments`
- 독립 기능의 에이전트: `SpecialistAgentCreator`
- 비서에서 붙이기와 떼기를 거절하는 곳: `AgentConnectionController`
- 연결 화면의 안내: `connectedNotice`(`web/packages/shared/src/lib/connector-onboarding.ts`)

서버의 붙이기와 화면은 구현했다. `POST /api/v1/connections/{id}/specialist` 를 없애는 일은 [설계](design.md) 의 「PR 나눔」 의 PR3 이다.
