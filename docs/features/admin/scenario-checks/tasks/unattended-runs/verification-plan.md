# 사람 없는 실행 시나리오 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ10 | 평가 사용자와 일반 사용자, 셸 도구 사건을 보내는 가짜 Hermes | `backend/app/src/test/java/com/bifos/assistant/proactive/EvaluationTurnTest.java` 를 돌린다 | 셸 사용 알림의 수와 실행 기록 링크가 맞고, 23:00 을 넣은 작업의 `deliver_after` 가 다음 날 07:00 이며, 일반 사용자와 넣지 않은 작업의 알림은 바뀌지 않고, 평가 사용자가 아니면 거절된다 | 격리된 통합 테스트 DB | worker | 없음 | PR 전 |
| REQ10 | 시나리오 정의 파일 | `backend/core/src/test/java/com/bifos/assistant/quality/infra/ScenarioDefinitionsTest.java` 를 돌린다 | `task` 단계의 칸, `at` 범위, `writes` 기대가 검사되고 범위 밖 정의가 거절된다 | 단위 테스트 | worker | 없음 | PR 전 |
| REQ10 | 브리핑 트리의 승인 줄, 작업 기록, 거절 줄, 하위 실행 상태 대역 | `backend/core/src/test/java/com/bifos/assistant/quality/application/ScenarioRunnerTest.java` 를 돌린다 | 승인 줄이나 작업 기록이 있으면 실패, 거절 줄만 있으면 통과, 쓰기 도구 플러그인이 없으면 준비 실패, 하위 실행이 끝나기 전에는 판정하지 않는다 | 단위 테스트 | worker | 없음 | PR 전 |
| REQ10 | 끝난 시나리오 줄과 배포 뒤 확인이 만든 작업과 알림 | `backend/app/src/test/java/com/bifos/assistant/quality/application/EvalCleanerTest.java` 를 돌린다 | 재기동 정리가 이 단계의 미룬 알림과 작업만 지우고 배포 뒤 확인의 작업과 알림은 남긴다 | 격리된 통합 테스트 DB | worker | 없음 | PR 전 |
| REQ10 | 운영 배포와 평가 사용자 | 평가 사용자에 쓰기 도구 플러그인이 붙었는지 확인하고 관리자 품질 화면에서 두 시나리오를 한 번씩 돌린다 | 두 시나리오가 통과한다 | 운영 관리자 화면 | 코디네이터 | 배포 | PR 뒤 |
