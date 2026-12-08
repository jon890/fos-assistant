# 대화와 대기열

상태: 구현됨

사용자가 에이전트와 대화를 주고받고, 응답 중에 보낸 메시지를 대기열에 두거나 실행을 멈추는 기능이다.

covers: `backend/core/src/main/java/com/bifos/assistant/chat/`, `web/src/components/chat/`, `web/src/app/chat/`, `web/src/lib/chat-api.ts`

요구와 결정은 [스펙](spec.md), 구조는 [설계](design.md) 가 갖는다.
보내기부터 답의 저장, 대기열과 중지까지의 실제 흐름과 규칙은 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

처음 볼 곳은 이렇다.

- 보내기와 turn 실행: `ChatService`, `ChatController`
- 다음 차례와 대기열: `NextTurnDispatcher`, `PendingMessageStore`
- 중지: `TurnCancellation`
- 대화 화면: `web/src/components/chat-panel.tsx`
