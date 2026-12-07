# 실행하지 못한 승인과 완료한 일 넓히기 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ10 | 정책이 막는 도구, 연결이 준비되지 않은 도구, 원고가 바뀐 원고 저장 승인 | 각각 승인을 누르고 승인 줄의 까닭 코드를 읽는다(`ConnectorActionServiceTest`, `ContentDraftJobsTest`) | 정책은 `policy_denied`, 연결 미비는 `not_executable`, 원고 바뀜은 `draft_stale` | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ10 | 실행하지 못한 승인 줄과 사람이 거절한 줄 | 확인 API 를 부른다(`ConnectorActionServiceTest`) | 실행하지 못한 줄은 `acknowledged_at` 이 적히고 상태는 `REJECTED`, 사람이 거절한 줄은 `CONNECTOR_ACTION_NOT_PENDING` | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ10 | 사람이 거절한 승인, 만료 승인, 확인 전후의 실행하지 못한 승인, `replaced`, `draft_stale`, 확인하지 않은 결과 모름, 넘기기가 열린 승인 | 완료한 일을 읽는다(`FinishedWorkServiceTest`) | 거절과 만료는 그만둠, 확인한 실행하지 못한 줄만 실패, 나머지는 줄이 없음 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ10 | 옛 결과 모름 줄과 옛 실행하지 못한 줄 | 마이그레이션 SQL 을 적용한 뒤 완료한 일과 확인 칸을 읽는다(`OldRefusalAcknowledgeMigrationTest`) | 확인 칸이 실행 시각과 결정 시각으로 차고 완료한 일에 없다 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ7 | 범위 경계 앞뒤의 끝난 기록 | `before` 를 주고 읽는다(`FinishedWorkServiceTest`, `FinishedWorkControllerTest`) | 그 날 앞 7일만 들고 `to`, `earlier` 가 맞으며, 오늘 뒤 `before` 는 400, 인자 없는 응답 범위는 지금과 같다 | H2 통합 테스트, MockMvc | worker | 없음 | PR 전 |
| REQ7 | 지금 할 일 화면 | `todo-screen.spec.ts` 를 데스크톱과 모바일로 돌린다 | 지금 화면이 그대로 돈다 | 로컬 브라우저 테스트 | worker | 없음 | PR 전 |
