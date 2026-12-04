# 큰 작업 카드 PR1-3 인수 검증 계획

이 PR 은 일을 만드는 도구를 켜지 않는다. 위임 결과의 알림 줄 없애기와 웹은 크기 때문에 다음 PR 로 미뤘다(index.json deferred). 일은 테스트가 `SubtaskScheduler.create` 로 만든다. 비서가 일을 나누는 판단(REQ1)과 도구 인자는 PR1-4 가 검증한다.

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ6 | 하위 작업 셋인 일 하나, 깨우기 켜짐 | `backend/src/test/java/com/bifos/assistant/orchestration/WorkResultAnswerTest.java` 를 돌린다 | 셋이 차례로 끝나도 자동 turn 은 하나, `SYSTEM` 줄 없음, 묶음의 `work_id` 가 그 일, 입력에 세 결과가 `<external-data>` 안에 있음 | 가짜 Hermes 와 H2 의 Spring 통합 테스트 | worker | 없음 | PR 전 |
| REQ6 | 일부 실패인 일, 모두 실패인 일, 일 그만두기, 독립된 일 둘 | 같은 테스트의 해당 사례 | 일부 실패는 결과 답 하나에 못 한 것이 적힘, 끝남 없는 일과 그만둔 일은 결과 답 없음, 독립된 일 둘은 자동 turn 둘 | 같다 | worker | 없음 | PR 전 |
| REQ6 | 자동 turn 상한에 닿은 대화나 깨우기가 꺼진 대화의 끝난 일 | 같은 테스트의 상한 사례와 다시 전달 호출, `backend/src/test/java/com/bifos/assistant/orchestration/WorkResultAbandonTest.java` | 묶음이 실행 없는 `FAILED`, 다시 전달로 같은 입력의 turn 이 열림 | 같다 | worker | 없음 | PR 전 |
| REQ2 | 하위 작업 셋인 일, 하위 작업 하나인 일, 고정 시계 | `backend/src/test/java/com/bifos/assistant/connector/handoff/WorkTaskCardsTest.java` | 셋인 일은 저장 직후 카드 하나와 `subtasks` 셋, 하위 작업 실행이 따로 카드가 되지 않음. 하나인 일은 30초 전 카드 아님과 `recheckAt` | 같다 | worker | 없음 | PR 전 |
| REQ5 | 줄 상태 조합 | `backend/src/test/java/com/bifos/assistant/connector/handoff/application/WorkCardStateTest.java` 와 `WorkTaskCardsTest` 의 넘기기 사례 | 확인 필요 줄이 있으면 카드 확인 필요, 기다리는 줄만 남으면 진행 중, 결과를 정리하는 중은 진행 중, 끝남 섞인 실패는 끝남, 모두 실패는 실패, 모두 그만둠은 그만둠 | 단위 테스트와 Spring 통합 테스트 | worker | 없음 | PR 전 |
