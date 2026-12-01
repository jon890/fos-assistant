# 월말 지출 리뷰와 절감 목표

상태: 설계까지

말일 저녁에 비서가 그 달 지출 리뷰를 기본 대화에 남기고 다음 달 절감 목표를 항목마다 금액으로 제안하며, 사용자가 확정한 목표를 달 중간의 아침 브리핑과 다음 리뷰에서 비교하는 기능이다. 합의한 변경과 단계는 [스펙](spec.md)이 갖고, 이 파일은 지금 동작하는 것만 적는다.

covers: `backend/src/main/java/com/bifos/assistant/task/application/TaskSchedule.java`

## 요구

아직 구현하지 않았다. 지금은 사용자가 대화에서 부탁하면 가계부 플러그인 스킬의 월 리포트 절차로 리뷰하고, 진행 중인 달에는 목표 금액을 내지 않는다. 예약 작업은 [예약 작업](../schedule/README.md), 아침 브리핑은 [기본 대화 하나 스펙](../../chat/single-chat-ui/spec.md) 의 REQ11, REQ12 가 갖는다.
