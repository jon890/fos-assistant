# 살펴보기 결과 메시지

상태: 일부 구현

covers: `backend/src/main/java/com/bifos/assistant/chat/conversation/application/RoomResults.java`, `web/src/components/chat/result-message.tsx`, `web/src/lib/room.ts`

먼저 살펴보기 결과를 기본 대화에 출처 아이콘과 다음 할 일이 보이는 메시지로 남기는 기능이다. 범위와 인수 조건은 [스펙](spec.md)이, 저장 모양과 모듈 책임은 [설계](design.md)가 갖는다.

## 지금 동작

- 기본 대화의 `SYSTEM` 줄 가운데 머리가 `[결과 메시지] ` 인 줄을 결과 메시지로 읽는다. Control Plane 은 `RoomLines` 와 `RoomResults` 가, 화면은 `web/src/lib/room.ts` 가 같은 머리와 같은 규칙으로 읽는다.
- 결과 메시지는 옮긴 줄과 같은 규칙을 받는다. 다시 생성과 질문 묶음에서 빠지고, 답장으로 집으면 JSON 대신 "이름의 결과" 로 시작하는 읽을 수 있는 글이 바깥 글로 감싸여 들어간다.
- 화면은 결과 메시지를 저장된 에이전트 이름표를 단 답 줄로 그린다. 줄마다 출처 아이콘과 평문, 원문과 연결 화면과 승인 자리 링크, 답장하기와 자세히 보기 단추, 그 결과의 할 일 제안 카드를 둔다. 플러그인 아이콘은 `GET /api/v1/connectors/icons`(카탈로그 캐시만 읽는다)로 받는다.
- 살펴보기는 아직 결과 메시지를 쓰지 않는다. 끝나면 지금처럼 회색 요약 줄을 남긴다. 결과 메시지를 만드는 일(출처 사실 조회, 줄 규칙, 남길지 판정)은 다음 PR 이다.

지금 살펴보기와 그 요약 줄은 [먼저 살펴보기](../proactive/README.md) 의 "대화에 남는 것" 절이 갖는다.
