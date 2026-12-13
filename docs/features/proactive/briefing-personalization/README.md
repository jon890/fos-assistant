# 아침 브리핑 맞춤 지침과 웹 로그인 서비스

상태: 구현됨

covers: `backend/core/src/main/java/com/bifos/assistant/task/application/BriefingTargets.java`, `backend/core/src/main/java/com/bifos/assistant/task/application/BriefingWebReads.java`

설정의 ‘아침 브리핑’에서 전체 지침과 서비스별 지침을 적는다. 예를 들어 전체 지침에 “월요일에는 이번 주 일정을 먼저 알려 줘”라고 쓰고, 플러그인이 없는 타임트리는 웹 서비스로 추가해 오늘과 내일 일정을 읽도록 할 수 있다.

설정부터 결과 확인과 로그인 복구까지는 [흐름](flow.md)에 정리했다. 요구와 결정은 [스펙](spec.md), 구현 구조는 [설계](design.md)를 참고한다.

## 배포 후 확인

평가 전용 사용자로 맞춤 지침 평가 묶음(`briefing-personalization`, `a1a65bdf`)을 실행해 7문항을 모두 통과했다.

2026-12-13에는 평가 묶음으로 실제 로그인한 사이트를 읽는 과정을 확인할 수 없어 사용자 계정으로 브리핑을 직접 실행했다. 타임트리를 웹 서비스로 추가하자 오늘과 내일 일정이 나왔고, 비서가 ‘타임트리 날짜별 일정 읽기 요령’을 작업 지식에 남겼다.
