# 대화 기록 나눠 불러오기

상태: 구현됨

긴 대화에서 최근 메시지부터 열고 위로 스크롤해 앞선 기록을 이어 읽는 기능이다.

covers: `backend/core/src/main/java/com/bifos/assistant/chat/conversation/application/MessagePages.java`, `backend/core/src/main/java/com/bifos/assistant/chat/turn/presentation/MessageHistoryViews.java`, `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/ChatConversationQueries.java`, `backend/core/src/main/java/com/bifos/assistant/chat/turn/presentation/ChatController.java`, `web/src/lib/message-pages.ts`, `web/src/components/chat/use-message-pages.ts`, `web/src/components/chat/use-page-anchors.ts`, `web/src/components/chat/page-gap.tsx`, `web/src/components/chat/use-conversation-history.ts`, `web/src/components/chat/message-list.tsx`

변경 범위와 인수 조건은 [스펙](spec.md), 구조와 PR 나눔은 [설계](design.md)에 있다.
## 지금 동작

서버는 `GET /api/v1/chat/conversations/{id}/messages/page` 로 대화 기록을 단위 30개씩 준다. 인자가 없으면 최근 30개이고, `before`, `after`, `around`, `aroundExecution` 가운데 하나로 범위를 고른다. 응답은 `{ messages, hasOlder, hasNewer }` 다.

- 단위는 다른 줄이 대신하지 않은 줄이다. 알림 줄과 steer 말풍선도 하나씩 세고, 다시 생성한 답은 마지막 버전 하나로 센다. 앞 버전은 같은 응답에 담고 세지 않는다.
- 앞쪽으로 읽은 범위의 맨 앞이 묶음 중간이면 그 묶음의 시작 줄(질문, 예약 묶음이면 시작 알림 줄)까지 더 준다.
- 부가 정보(첨부, 결과물, 전달 상태, 위임 결과, 맡김 표시, 자동 turn 알림 상태)는 받은 줄로만 묻는다. 범위 밖 답장 원문은 상자만 만든다.
- 커서 번호가 그 대화의 메시지가 아니면 `MESSAGE_NOT_FOUND`, 인자가 둘 이상이면 `VALIDATION_FAILED` 다.
- `GET .../memory-uses` 는 `executionIds`(쉼표로 나눈 번호, 최대 100개)로 그 대화 답 줄의 실행만 묻는다.

대화 기록을 읽는 조회는 이것 하나다. 옛 전체 조회(`GET .../messages`)와 그 웹 라우트는 지웠다. E2E 검사와 모델 평가 도구는 `hasOlder` 가 거짓이 될 때까지 `before` 로 이어 받아 전체를 모은다.

- 대화를 열면 최근 30개를 받아 맨 아래에 둔다. 목록 맨 위가 화면 가까이(한 화면 높이 안) 오면 `before` 로 앞선 30개를 받아 위에 붙이고, 화면 맨 위에 걸친 메시지를 같은 자리에 둔다. `hasOlder` 가 거짓이면 더 묻지 않는다.
- 받은 범위(단위 번호의 `low`, `high`)를 따로 둔다. 범위 사이는 "아직 불러오지 않은 대화" 구간으로 그리고, 그 위 끝은 `after`, 아래 끝은 `before` 로 받는다. 맞닿으면 구간이 사라진다. 버전 접기와 줄 배치는 범위마다 따로 한다.
- 끝마다 요청은 하나다. 실패하면 그 끝에 "대화를 불러오지 못했어요"와 "다시 시도"가 보이고, 누르면 같은 커서로 다시 묻는다.
- 답장 상자, 맡긴 일 카드의 대화 이동과 "결과 보기", "다시 맡기기"는 받지 않은 줄이면 `around`(메시지 번호)나 `aroundExecution`(실행 번호)으로 주변을 받아 연다. 받지 못하면 목록 아래에 "원래 메시지를 불러오지 못했어요"를 잠시 보인다.
- 답이 끝나거나 연결이 다시 붙으면 최근 30개만 다시 받아 끝부분을 바꾼다. 받은 범위와 겹치지 않으면 빈 구간이 생긴다. 끝부분 밖의 알림 줄에서 결과를 다시 전달했으면 그 줄 주변을 한 번 더 받아 덮는다.
- "새 메시지" 단추와 맨 아래 따라가기는 끝부분만 본다. 끝부분은 마지막 최근 30개 조회가 받은 가장 작은 단위 번호 이상의 줄과 아직 저장되지 않은 줄이다. 질문 없이 알림 줄만 쌓인 기본 대화도 같아서, 앞선 기록을 붙이거나 구간을 채워도 켜지지 않는다.
- 새 메시지가 없어도 맨 아래에서 화면 높이보다 더 위로 올려 읽으면 같은 자리에 아래 화살표 단추("최근 대화로")가 보이고, 누르면 맨 아래로 간다. 위로 올린 스크롤만 단추를 켜므로 맨 아래로 내려가는 동안 다시 켜지지 않는다. 맨 아래 근처(100px 안)로 돌아오거나 대화를 바꾸면 숨는다. 새 메시지가 오면 같은 단추가 "새 메시지" 글로 바뀐다.
- 참고한 기억은 받은 답의 실행 번호를 100개씩 나눠 묻는다. 기억 기록과 참고한 기억을 다시 읽는 기준은 끝부분 답의 실행 번호와 보내는 중인지다.
