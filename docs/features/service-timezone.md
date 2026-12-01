# 서비스 시간대

서비스 전체가 시각을 `Asia/Seoul` 하나로 해석하게 하는 기능이다. 합의한 변경과 단계는 [스펙](service-timezone/spec.md), 구조와 PR 나눔은 [설계](service-timezone/design.md)가 갖고, 이 파일은 지금 동작하는 것만 적는다.

진행: 스펙 확인, 기술 설계 작성(2026-12-01). 구현 PR1~PR3 은 아직이다.

covers: `web/src/components/task/task-form.tsx`, `web/src/components/agent/agent-proactive-schedule-section.tsx`, `web/src/components/agent/agent-event-watch-section.tsx`, `backend/src/main/java/com/bifos/assistant/task/application/ProactiveQuietHours.java`

## 요구

아직 구현하지 않았다. 지금은 예약 작업, 매일 깨우기, 새 항목 살펴보기 화면마다 시간대 칸이 따로 있고, 나머지는 서울 기준으로 동작한다.
