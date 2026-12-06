# 월말 지출 리뷰와 절감 목표

상태: 구현됨

말일 저녁에 비서가 그 달 지출 리뷰를 기본 대화에 남기고 다음 달 절감 목표를 항목마다 금액으로 제안하며, 사용자가 확정한 목표를 달 중간의 아침 브리핑과 다음 리뷰에서 비교하는 기능이다. 합의한 변경과 단계는 [스펙](spec.md)과 [기술 설계](design.md)가 갖고, 이 파일은 지금 동작하는 것만 적는다.

covers: `backend/core/src/main/java/com/bifos/assistant/task/application/TaskSchedule.java`, `backend/core/src/main/java/com/bifos/assistant/task/application/ConnectorScheduledTasks.java`

## 요구

이 기능은 두 저장소에 걸친다. fos-assistant 는 가계부라는 이름을 모르고 플러그인 선언을 읽는 범용 흐름만 갖는다. 리뷰 절차, 목표 계산, 80% 판정은 가계부 플러그인과 가계부 서버(fos-accountbook)가 갖는다.

- 가계부를 연결하면 그 사용자의 예약 작업 "말일 지출 리뷰"(매달 말일 20:00, 서비스 시간대)가 켜진 채 생긴다. 가계부 플러그인이 `scheduled_tasks` 로 선언한 작업이다. 사용자는 작업 화면에서 보통 작업처럼 시각을 바꾸고 멈추고 지운다. 연결을 끊으면 멈추고 다시 연결하면 다시 켠다. 생성과 수명, 발화 규칙은 [예약 작업](../schedule/README.md)의 "연결이 만든 작업" 이 갖는다.
- 발화하면 가계부 연결이 붙은 전문 에이전트에게 가계부 스킬로 맡기고, 입력 끝에 이번 실행 시각과 직전 실행 시각을 붙인다. 결과는 기본 대화에 답 하나로 남고 웹 푸시 한 줄이 간다.
- 리뷰 내용은 가계부 스킬의 월말 리뷰 절차(fos-accountbook `plugin/skills/accountbook-api/references/month-end-review.md`)가 정한다. 카테고리별 합계, 전월 대비와 평소 대비, 예산 초과, 목표 대비, 줄일 항목과 까닭, 다음 달 목표 제안을 계산 스크립트의 숫자로 쓰고, 마감 전이면 그렇다고 밝힌다. 줄일 항목이 없으면 목표를 내지 않는다.
- 목표는 가계부의 가족 단위 월 목표에 저장한다. 리뷰 끝에 목표 저장 도구 `update_monthly_goals` 의 승인 카드가 뜨고, 사용자가 승인해야 저장된다. 금액을 고치면 고친 카드가 앞 카드를 거절로 닫는다(도구 선언 `pending: "replace"`, [플러그인 도구 정책](../../connectors/connector-policy/README.md)의 "승인이 필요한 호출"). 달 중간에 "이번 달 외식 목표 20만 원" 처럼 대화로 정해도 같은 카드를 쓴다. 가계부 예산 한도는 바뀌지 않는다.
- 아침 브리핑은 가계부의 줄 도구 `get_briefing_lines` 로 이번 달 목표의 80% 를 넘은 항목을 한 줄로 받는다. 사용자가 "아침 브리핑" 화면에서 가계부를 켜 둔 동안만 받고, 다른 고를 것이 없어도 그 줄로 브리핑 답과 푸시가 생긴다. 공통 장치는 [브리핑 줄](../briefing-lines/README.md)과 [아침 브리핑](../proactive/README.md#아침-브리핑)이 갖는다.
- 사용자가 대화에서 지출 리뷰를 부탁하면 같은 월말 리뷰 절차로 답한다.

배포 뒤 확인은 기능 묶음 `spending-review`(`backend/core/src/main/resources/quality/bundles/spending-review.json`)다. 평가 사용자에게 정기 작업을 선언한 연결이 있으면 그 선언 지시로 대화를 열어 전문 에이전트에게 맡기는지 본다. 그런 연결이 없으면 문항을 건너뛴다.

완료 증거(2026-12-02, 운영 배포 `345497702`): `spending-review` 묶음 평가는 문항 1개가 건너뜀이라 돌린 문항이 0개였고, 분모가 0이라 결과가 실패로 나왔다. 평가 사용자에게 가계부 연결이 없어서다. 가계부 플러그인 선언에 `scheduled_tasks` 가 있는 것은 확인했다. 평가 사용자에게 가계부 연결을 준비해 다시 평가할지는 남은 일이다.
