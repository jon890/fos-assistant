# 지금 화면과 알림, 할 일

상태: 구현됨

사용자가 묻지 않아도 지금 볼 항목을 고르는 판정과, 할 일과 알림을 남기는 기능이다.

covers: `backend/core/src/main/java/com/bifos/assistant/attention/`, `backend/core/src/main/java/com/bifos/assistant/followup/`, `backend/core/src/main/java/com/bifos/assistant/notification/`, `web/src/components/notification/`, `web/src/app/now/`, `web/src/app/notifications/`, `web/src/lib/notification-api.ts`

에이전트가 할 일을 제안하면 기본 대화의 제안 카드로 보이고, 사람이 받아들인 것만 챙긴다. 승인 요청이나 예약 작업 결과 같은 원인이 생기면 알림 줄을 남기고 사용자 단위 SSE 와 웹 푸시로 알린다.
지금 볼 항목을 고르는 판정(`attention`)은 화면 없이 관리자 지표가 읽는 API 로만 남았다.
할 일의 상태와 제안 도구, 제안 억제, 알림 종류와 웹 푸시, 판정의 후보와 억제, 지표의 실제 흐름과 계약은 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

처음 볼 곳은 이렇다.

- 할 일: `backend/core/src/main/java/com/bifos/assistant/followup/application/FollowUpService.java`, 제안 도구는 `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpFollowUpTools.java`
- 알림: `backend/core/src/main/java/com/bifos/assistant/notification/application/NotificationService.java`, 웹 푸시는 `backend/core/src/main/java/com/bifos/assistant/notification/application/PushDispatcher.java`
- 지금 화면의 판정: `backend/core/src/main/java/com/bifos/assistant/attention/application/AttentionService.java`
