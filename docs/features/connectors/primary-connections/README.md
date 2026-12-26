# 연결한 서비스를 기본 비서가 직접 쓰기

상태: 구현됨

서비스를 연결하면 새 에이전트 없이 기본 비서에 붙어, 비서가 그 도구로 직접 일하는 기능이다. 커리어처럼 자기 작업 공간에서 스킬을 돌리는 독립 기능만 별도 에이전트를 둔다.
요구와 결정은 [스펙](spec.md), 구조와 옮기는 방법은 [설계](design.md) 가 갖는다. 붙이기의 실제 차례와 다시 붙이기는 [플러그인 연결 흐름](../connector/flow.md#연결-뒤-붙이기) 이 갖는다.

covers: `backend/core/src/main/java/com/bifos/assistant/connector/connection/application/ConnectionAttachments.java`, `backend/core/src/main/java/com/bifos/assistant/connector/connection/application/SpecialistAgentCreator.java`

처음 볼 곳은 이렇다.

- 어디에 붙일지와 다시 붙이기: `ConnectionAttachments`
- 독립 기능의 에이전트: `SpecialistAgentCreator`
- 비서에서 붙이기와 떼기를 거절하는 곳: `AgentConnectionController`
- 연결 화면의 안내: `connectedNotice`(`web/packages/shared/src/lib/connector-onboarding.ts`)

## 정한 규칙

| 규칙 | 까닭 | 정한 날 |
| --- | --- | --- |
| 연결한 서비스는 기본 비서에 저절로 붙고 비서가 그 도구를 직접 쓴다 | 에이전트에게 맡기면 실행이 하나 더 돌고, 사용자는 자기가 만들지 않은 에이전트의 이름을 본다 | 2026-12-24 |
| 셸이 필요한 플러그인만 그 기능의 에이전트를 만들어 붙인다. 플러그인 이름으로 고르지 않는다 | 자기 작업 공간에서 스킬을 돌리는 기능만 따로 둘 까닭이 있고, 이름으로 고르면 Control Plane 이 서비스를 알게 된다 | 2026-12-24 |
| 비서에서만 연결을 떼는 길은 없다. 그만 쓰려면 연결을 끊는다 | 준비된 연결이 비서에 없으면 서버가 주기적으로 다시 붙인다 | 2026-12-24 |
| 독립 기능의 연결을 끊었다 다시 이으면 쓰던 에이전트에 다시 붙인다 | 그 에이전트의 이름과 기억을 이어 쓴다 | 2026-12-24 |
| 이미 만든 서비스 담당 에이전트는 코드로 지우거나 옮기지 않는다 | 사용자가 고친 이름, 성격, 기억 설정이 말없이 사라진다 | 2026-12-24 |

이 규칙 때문에 메일처럼 남이 쓴 글이 다른 서비스의 도구도 가진 비서의 실행에 들어온다. 어디까지 막는지는 [플러그인 도구 정책](../connector-policy/flow.md) 의 "흐름 판정 표" 가 갖는다.
