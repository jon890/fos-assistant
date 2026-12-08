# Phase 02. 작업 모듈의 평가 발화 진입점과 알림 시각 포트

**Execution profile**: standard

## 목표

평가 사용자의 예약 작업 하나를 만들고, 시각을 등록한 뒤 기다림 줄을 만들어 즉시 발화하며, 셸 사용 알림의 보낼 시각에만 넣은 시각을 쓴다.

**범위 외**: 시나리오 정의와 판정(phase 03).

## 컨텍스트

**요구사항**: REQ10

**근거 문서**: `docs/features/admin/scenario-checks/design.md` 의 "사람 없는 실행의 셸 알림과 조용한 시간 (PR6)" 과 DECISION8, DECISION9

## 의도 메모

- 서버 `Clock` 을 바꾸지 않는다. 작업 번호로 묻는 포트만 쓴다.
- 기다림 줄은 시각 등록이 끝난 뒤 `fireEvaluationTurn` 이 만든다. 정기 시작기는 줄이 없으면 고를 것이 없다.

## 작업 항목

### 1. 포트와 구현

`task/application/port/EvaluationNoticeClock` 과 품질 모듈의 `ScenarioNoticeClock` 을 더하고 `TaskNotices` 가 셸 사용 알림에만 쓴다.

### 2. 진입점

`task/application/EvaluationTurns` 에 `prepareEvaluationTurn`, `fireEvaluationTurn`, `archiveEvaluationTurn`, `turnRoots` 를 둔다. `EvaluationBriefingRun` 에 루트 실행 번호를 더한다.

### 3. 테스트

`EvaluationTurnTest` 가 가짜 Hermes 의 셸 도구 사건으로 알림 수, 실행 기록 링크, 23:00 의 `deliver_after`, 다른 사용자와 넣지 않은 작업의 알림, 평가 사용자가 아닌 진입의 거절, 정기 시작기와 함께 돌린 경우를 본다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :app:test --tests 'com.bifos.assistant.proactive.EvaluationTurnTest' --tests 'com.bifos.assistant.proactive.EvaluationBriefingTest' :core:test --tests 'com.bifos.assistant.task.application.TaskNoticesBodyTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/task/application/port/EvaluationNoticeClock.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/quality/infra/ScenarioNoticeClock.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/task/application/TaskNotices.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/task/application/EvaluationTurns.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/task/application/dto/EvaluationBriefingRun.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/task/infra/TaskRepository.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/task/application/TaskNoticesBodyTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/quality/application/ScenarioRunnerTest.java` | 수정 (발화 상태의 새 칸) |
| `backend/app/src/test/java/com/bifos/assistant/proactive/EvaluationTurnTest.java` | 신규 |
