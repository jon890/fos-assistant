# 대화 기록 나눠 불러오기

상태: 일부 구현

상태: 일부 구현

긴 대화에서 최근 메시지부터 열고 위로 스크롤해 앞선 기록을 이어 읽는 기능이다. 현재 웹은 대화를 열면 저장된 메시지 전체를 조회한다.

covers: `backend/src/main/java/com/bifos/assistant/chat/conversation/application/MessagePages.java`, `backend/src/main/java/com/bifos/assistant/chat/turn/presentation/MessageHistoryViews.java`, `backend/src/main/java/com/bifos/assistant/chat/turn/application/ChatConversationQueries.java`, `backend/src/main/java/com/bifos/assistant/chat/turn/presentation/ChatController.java`, `web/src/components/chat/use-conversation-history.ts`, `web/src/components/chat/message-list.tsx`

변경 범위와 인수 조건은 [스펙](spec.md), 구조와 PR 나눔은 [설계](design.md)에 있다.
## 지금 동작

서버는 `GET /api/v1/chat/conversations/{id}/messages/page` 로 대화 기록을 단위 30개씩 준다. 인자가 없으면 최근 30개이고, `before`, `after`, `around`, `aroundExecution` 가운데 하나로 범위를 고른다. 응답은 `{ messages, hasOlder, hasNewer }` 다.

- 단위는 다른 줄이 대신하지 않은 줄이다. 알림 줄과 steer 말풍선도 하나씩 세고, 다시 생성한 답은 마지막 버전 하나로 센다. 앞 버전은 같은 응답에 담고 세지 않는다.
- 앞쪽으로 읽은 범위의 맨 앞이 묶음 중간이면 그 묶음의 시작 줄(질문, 예약 묶음이면 시작 알림 줄)까지 더 준다.
- 부가 정보(첨부, 결과물, 전달 상태, 위임 결과, 맡김 표시, 자동 turn 알림 상태)는 받은 줄로만 묻는다. 범위 밖 답장 원문은 상자만 만든다.
- 커서 번호가 그 대화의 메시지가 아니면 `MESSAGE_NOT_FOUND`, 인자가 둘 이상이면 `VALIDATION_FAILED` 다.
- `GET .../memory-uses` 는 `executionIds`(쉼표로 나눈 번호, 최대 100개)로 그 대화 답 줄의 실행만 묻는다.

웹은 아직 옛 전체 조회(`GET .../messages`)를 쓴다. 웹 적용은 다음 PR 이다.
