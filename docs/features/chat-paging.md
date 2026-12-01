# 대화 기록 나눠 불러오기

긴 대화에서 최근 메시지부터 열고 위로 스크롤해 앞선 기록을 이어 읽는 기능이다. 현재 웹은 대화를 열면 저장된 메시지 전체를 조회한다.

covers: `backend/src/main/java/com/bifos/assistant/chat/turn/application/ChatConversationQueries.java`, `backend/src/main/java/com/bifos/assistant/chat/turn/presentation/ChatController.java`, `web/src/components/chat/use-conversation-history.ts`, `web/src/components/chat/message-list.tsx`

변경 범위와 인수 조건은 [스펙](chat-paging/spec.md), 구조와 PR 나눔은 [설계](chat-paging/design.md)에 있다.
지금 단계: 기술 설계를 마쳤고 구현은 아직 없다.
