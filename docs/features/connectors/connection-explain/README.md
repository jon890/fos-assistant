# 연결하기 전과 뒤에 할 수 있는 일과 비밀값 보관 설명

상태: 구현됨

covers: `backend/core/src/main/java/com/bifos/assistant/connector/connection/application/ConnectionSecretCopies.java`, `web/packages/shared/src/lib/connection-explain.ts`

플러그인을 연결하기 전에는 무엇을 맡길 수 있고 어떻게 실행하는지, 값을 넣을 때는 그 값을 어떻게 지키는지, 연결한 뒤에는 지금 할 수 있는 일을 보이는 기능이다. 대화의 연결 카드와 연결 하나의 화면이 같은 사실을 쓴다.
요구와 문장, 결정은 [스펙](spec.md) 이, 판정과 응답 칸, PR 나눔은 [설계](design.md) 가 갖는다. 저장한 로그인의 설명은 [연결마다 할 수 있는 일과 안전 장치 설명](../connection-guide/README.md) 이 갖는다.

처음 볼 곳은 이렇다.

- 도구를 실행하는 방식 한 값: `ConnectorToolPolicies.actionSummary`
- 값의 사본이 에이전트 설정에 남는지: `ConnectionSecretCopies`
- 사용자가 에이전트에서 직접 뗀 연결을 비서에게 알리기: `ConnectorNameLookup.detachedConnectorNames`
- 상태마다 머리 글, 도구 묶기와 화면 문장: `web/packages/shared/src/lib/connection-explain.ts`
- 연결 하나의 화면의 할 수 있는 일: `web/src/components/connector/connection-abilities.tsx`
