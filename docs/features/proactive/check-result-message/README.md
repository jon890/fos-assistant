# 살펴보기 결과 메시지

상태: 구현됨

covers: `backend/core/src/main/java/com/bifos/assistant/chat/conversation/domain/RoomResults.java`, `backend/core/src/main/java/com/bifos/assistant/proactive/check/application/CheckResultLines.java`, `backend/core/src/main/java/com/bifos/assistant/proactive/check/application/CheckSpotAnswerResults.java`, `web/src/components/chat/result-message.tsx`, `web/src/lib/room.ts`

먼저 살펴보기 결과를 기본 대화에 출처 아이콘과 다음 할 일이 보이는 메시지로 남기는 기능이다. 범위와 인수 조건은 [스펙](spec.md)이, 저장 모양과 모듈 책임은 [설계](design.md)가 갖는다.

남기는 때와 줄을 만드는 규칙, 화면이 읽고 그리는 방식, 승인 뒤 점검 자리에서 답을 이어 가도록 구현한 흐름은 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

현재 승인 범위에서는 승인 뒤 점검 자리에서 이어진 답이 생기지 않는다. [스펙의 사용자 결정](spec.md#요구사항과-인수-조건)에 발생 조건을 기록했다.

처음 볼 곳은 이렇다.

- 남기기: `backend/core/src/main/java/com/bifos/assistant/proactive/check/application/CheckResultMessages.java`
- 줄 만들기: `backend/core/src/main/java/com/bifos/assistant/proactive/check/application/CheckResultLines.java`
- 승인 뒤 이어진 답: `backend/core/src/main/java/com/bifos/assistant/proactive/check/application/CheckSpotAnswerResults.java`
- 화면: `web/src/components/chat/result-message.tsx`, 줄 읽기는 `web/src/lib/room.ts`
