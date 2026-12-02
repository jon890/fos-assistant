# 월말 지출 리뷰와 절감 목표

상태: 일부 구현

말일 저녁에 비서가 그 달 지출 리뷰를 기본 대화에 남기고 다음 달 절감 목표를 항목마다 금액으로 제안하며, 사용자가 확정한 목표를 달 중간의 아침 브리핑과 다음 리뷰에서 비교하는 기능이다. 합의한 변경과 단계는 [스펙](spec.md)이 갖고, 이 파일은 지금 동작하는 것만 적는다.

covers: `backend/src/main/java/com/bifos/assistant/task/application/TaskSchedule.java`, `backend/src/main/java/com/bifos/assistant/task/application/ConnectorScheduledTasks.java`

## 요구

플러그인이 선언한 정기 작업(F1a)과 앞 카드 닫기(F1c)는 구현했다. 플러그인이 `scheduled_tasks` 를 선언하면 연결할 때 사용자의 예약 작업이 생기고, 발화 때 그 연결이 붙은 전문 에이전트에게 선언한 스킬로 맡긴다. 규칙은 [예약 작업](../schedule/README.md) 의 「연결이 만든 작업」 이 갖는다. 도구 선언 `pending: "replace"` 를 둔 도구는 고친 카드를 띄우면 같은 사용자의 앞 카드가 거절로 닫힌다. 규칙은 [플러그인 도구 정책](../../connectors/connector-policy/README.md) 의 「승인이 필요한 호출」 이 갖는다. 가계부의 말일 리뷰 선언과 목표 도구(fos-accountbook A2), 브리핑의 꼭 넣을 줄(F1b)은 아직 없다. 그래서 지금은 사용자가 대화에서 부탁하면 가계부 플러그인 스킬의 월 리포트 절차로 리뷰하고, 진행 중인 달에는 목표 금액을 내지 않는다. 아침 브리핑은 [기본 대화 하나 스펙](../../chat/single-chat-ui/spec.md) 의 REQ11, REQ12 가 갖는다.
