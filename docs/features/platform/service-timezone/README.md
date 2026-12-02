# 서비스 시간대

상태: 일부 구현

서비스 전체가 시각을 `Asia/Seoul` 하나로 해석하게 하는 기능이다. 합의한 변경과 단계는 [스펙](spec.md), 구조와 PR 나눔은 [설계](design.md)가 갖고, 이 파일은 지금 동작하는 것만 적는다.

진행: 예약 작업과 먼저 살펴보기의 일정과 알림을 서비스 시간대로 통일했다. 사용량 집계, 기한, 허락, 브리핑, 화면 표시도 공통 시간대를 읽는다. 작업 시간대 컬럼 제거가 남았다.

covers: `web/src/components/task/task-form.tsx`, `web/src/components/agent/agent-proactive-schedule-section.tsx`, `web/src/components/agent/agent-event-watch-section.tsx`, `backend/src/main/java/com/bifos/assistant/task/application/ProactiveQuietHours.java`

## 지금 동작

예약 작업, 매일 깨우기, 새 항목 살펴보기는 서비스 시간대를 쓴다. 예약 작업과 매일 깨우기의 시각 아래에는 「한국 시간 기준」 이 보인다. 새 항목 살펴보기는 서비스 시간대로 하루 상한을 센다. 매일 깨우기, 새 항목 살펴보기, 아침 브리핑은 서비스 시간대의 같은 조용한 시간 규칙을 쓴다.

서버가 시작할 때 옛 반복 작업의 다음 예정 시각을 서비스 시간대로 다시 계산한다. 한 번 실행 작업은 원래 순간을 유지한다. 옛 화면이 다른 시간대를 보내면 저장을 거절하고 화면을 새로 고치도록 안내한다.

서버는 `assistant.service-time.zone`, 화면은 `web/src/lib/service-time.ts` 에서 시간대를 읽는다. 사용량은 실행 시작 순간을 서비스 시간대의 날짜로 바꿔 집계한다. 매일 깨우기, 새 항목 살펴보기, 아침 브리핑의 설정 응답에는 시간대 칸이 없다.
