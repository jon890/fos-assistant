# 월말 지출 리뷰와 절감 목표

상태: 구현됨

말일 저녁에 비서가 그 달 지출 리뷰를 기본 대화에 남기고 다음 달 절감 목표를 항목마다 금액으로 제안하며, 사용자가 확정한 목표를 달 중간의 아침 브리핑과 다음 리뷰에서 비교하는 기능이다. 합의한 변경과 단계는 [스펙](spec.md)과 [기술 설계](design.md)가 갖는다.

covers: `backend/core/src/main/java/com/bifos/assistant/task/application/TaskSchedule.java`, `backend/core/src/main/java/com/bifos/assistant/task/application/ConnectorScheduledTasks.java`

가계부를 연결하면 말일 저녁의 예약 작업이 생기고, 발화하면 가계부 연결이 붙은 전문 에이전트가 가계부 스킬로 리뷰를 남긴 뒤 목표 저장 승인 카드를 띄운다. 확정한 목표는 아침 브리핑의 줄 하나로 다시 비교한다.
연결과 작업 수명, 발화, 목표 저장, 브리핑 비교의 실제 흐름은 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

처음 볼 곳은 이렇다.

- 연결이 만든 작업: `backend/core/src/main/java/com/bifos/assistant/task/application/ConnectorScheduledTasks.java`
- 말일 cron: `backend/core/src/main/java/com/bifos/assistant/task/application/TaskSchedule.java`
- 리뷰 절차와 목표 계산: 가계부 저장소(fos-accountbook)의 가계부 스킬

## 배포 뒤 확인

배포 뒤 확인은 기능 묶음 `spending-review`(`backend/core/src/main/resources/quality/bundles/spending-review.json`)다. 평가 사용자에게 정기 작업을 선언한 연결이 있으면 그 선언 지시로 대화를 열어 전문 에이전트에게 맡기는지 본다. 그런 연결이 없으면 문항을 건너뛴다.

완료 증거(2026-12-02, 운영 배포 `345497702`): `spending-review` 묶음 평가는 문항 1개가 건너뜀이라 돌린 문항이 0개였고, 분모가 0이라 결과가 실패로 나왔다. 평가 사용자에게 가계부 연결이 없어서다. 가계부 플러그인 선언에 `scheduled_tasks` 가 있는 것은 확인했다. 평가 사용자에게 가계부 연결을 준비해 다시 평가할지는 남은 일이다.
