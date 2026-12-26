# 지금 화면과 알림, 할 일

상태: 구현됨

비서가 제안한 일을 사람이 눌러 바로 진행하고, 대화 밖에서 생긴 일을 알림으로 남기는 기능이다.

covers: `backend/core/src/main/java/com/bifos/assistant/followup/`, `backend/core/src/main/java/com/bifos/assistant/notification/`, `web/src/components/notification/`, `web/src/app/now/`, `web/src/lib/notification-api.ts`

비서가 할 일을 제안하면 기본 대화의 제안 카드로 보이고, 사람이 "지금 바로 진행하기" 를 누르면 카드에 보인 글로 바로 시작한다. 누르지 않은 제안은 비서가 시작하지 않는다. 사용자가 같은 일을 대화에서 부탁하면 비서가 그 제안을 내리고 답 아래에 되돌릴 수 있는 한 줄로 알린다. 승인 요청이나 예약 작업 결과 같은 원인이 생기면 알림 줄을 남기고 사용자 단위 SSE 와 웹 푸시로 알린다.
지금 볼 항목을 고르던 판정과 그 API, 관리자 지표는 부르는 화면이 없어 지웠다.
할 일의 상태와 제안 도구, 제안 억제, 알림 종류와 웹 푸시의 실제 흐름과 계약은 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

처음 볼 곳은 이렇다.

- 할 일: `backend/core/src/main/java/com/bifos/assistant/followup/application/service/FollowUpService.java`, 제안 도구는 `backend/core/src/main/java/com/bifos/assistant/mcp/tool/followup/application/McpFollowUpTools.java`, 대화에서 시작한 제안은 `backend/core/src/main/java/com/bifos/assistant/followup/application/service/FollowUpChatStarts.java`
- 알림: `backend/core/src/main/java/com/bifos/assistant/notification/application/NotificationService.java`, 웹 푸시는 `backend/core/src/main/java/com/bifos/assistant/notification/application/PushDispatcher.java`
