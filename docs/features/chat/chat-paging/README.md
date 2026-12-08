# 대화 기록 나눠 불러오기

상태: 구현됨

긴 대화에서 최근 메시지부터 열고 위로 스크롤해 앞선 기록을 이어 읽는 기능이다.

covers: `backend/core/src/main/java/com/bifos/assistant/chat/conversation/application/MessagePages.java`, `backend/core/src/main/java/com/bifos/assistant/chat/turn/presentation/MessageHistoryViews.java`, `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/ChatConversationQueries.java`, `backend/core/src/main/java/com/bifos/assistant/chat/turn/presentation/ChatController.java`, `web/src/lib/message-pages.ts`, `web/src/components/chat/use-message-pages.ts`, `web/src/components/chat/use-page-anchors.ts`, `web/src/components/chat/page-gap.tsx`, `web/src/components/chat/use-conversation-history.ts`, `web/src/components/chat/message-list.tsx`

변경 범위와 인수 조건은 [스펙](spec.md), 구조와 PR 나눔은 [설계](design.md)에 있다.

나눠 받는 흐름과 규칙은 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

처음 볼 곳은 이렇다.

- 서버: `MessagePages`
- 화면: `web/src/components/chat/use-message-pages.ts`, `web/src/lib/message-pages.ts`
