# Phase 03. 차례 정하기와 실행 끝의 전이

**Execution profile**: standard

## 목표

사용자마다 4자리 안에서 차례 대기 줄을 시작하고, 실행이 끝나면 하위 작업을 옮기며, 일의 모든 줄이 끝나면 한 번 마무리 표시를 한다. 앞 하위 작업의 결과를 다음 하위 작업의 입력에 넣는다.

**범위 외**: `PAUSED` 전이와 다시 실행(PR1-2), 결과 답 자동 turn(PR1-3), 브라우저 차례(PR3).

## 컨텍스트

**요구사항**: REQ3, REQ4

**근거 문서**: `docs/features/agent/multi-task-card/design.md` 의 "차례 정하기", "앞 결과 넘기기", "멈춤과 조용한 이어 가기" 의 실행 끝 표(PAUSED 줄 제외), "실패와 일관성"

- 실행은 `DelegationRuns.run` 을 그대로 쓰되 session(줄의 두 칸)과 줄이 생긴 직후의 콜백을 받게 넓힌다. 서버 전체 자리(`tryAcquire`)는 차례 정하기가 얻고 `run` 이 돌려준다.
- 실행 끝은 `DelegationFinished` 사건(실행 스레드와 기동 정리 `RecoveredRunRecorder` 가 낸다)을 듣는다.
- 훑기 모양은 `NativeDelegationSweep` 을 따른다.

## 의도 메모

- 하위 작업 실행의 위임 키는 `subtask:<id>:<직전 실행 번호 또는 0>` 의 SHA-256 이다. `DelegationKey` 가 64자리 16진수만 받아서다. 회차마다 직전 실행이 달라 키가 겹치지 않는다.
- 사용자 한도 거절(`USER_BUSY`)과 `HERMES_BUSY` 는 실패가 아니라 `WAITING`(`resumed_at` 적음)으로 되돌리고 다시 차례 정하기를 부르지 않는다(DECISION15).
- 실패 뒤 줄은 `SKIPPED`, 그만둠 뒤 줄은 `STOPPED` 로 같은 잠금 안에서 바로 바꾼다. 4자리가 차 있어도 일이 마무리된다.
- 대화가 지워졌으면 시작하지 않고 `STOPPED` 로 둔다.

## 작업 항목

### 1. 설정

`DelegationProperties` 에 `maxRunningSubtasks`(4), `stepInputMaxChars`, `application.yml` 값.

### 2. 서비스

- `SubtaskScheduler`: 사용자 잠금, 4자리 셈, 순서(`resumed_at` 먼저, 그다음 `queued_at`), 시작 스레드
- `SubtaskTransitions`: 실행 끝의 전이, 뒤 줄 정리, 일의 마무리, 4자리 셈 port 구현
- `SubtaskInputs`: 지시와 앞 결과(`ExternalData` 로 감싸고 자른다)
- `SubtaskSweep`: 1분마다와 기동 직후, 놓친 전이, 오래된 `RUNNING` 되돌리기, 마무리, 차례 정하기
- turn 이 닫히면 그 사용자의 차례 정하기

### 3. ADR

`backend/docs/adr/` 에 "Control Plane 이 비서가 정한 하위 작업 목록과 앞뒤를 저장해 차례대로 시작한다" 를 쓰고 ADR-017 의 "workflow engine 이 되지 않는다" 를 부분 대체로 적는다. 번호는 `orch queue reserve --kind adr`.

### 4. 테스트

- `backend/src/test/java/com/bifos/assistant/orchestration/SubtaskSchedulerTest.java`: verification-plan 의 REQ3 사례
- `backend/src/test/java/com/bifos/assistant/orchestration/SubtaskChainTest.java`: verification-plan 의 REQ4 사례
- `backend/src/test/java/com/bifos/assistant/orchestration/application/SubtaskOrderTest.java`: 다시 줄 선 것 먼저

## 검증

```bash
cd backend && ./gradlew test --tests '*Subtask*' --tests '*UserExecutionLimit*' --tests '*AgentDelegationService*' --tests '*ArchitectureRules*'
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/orchestration/config/DelegationProperties.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/DelegationRuns.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/ChildExecutionRunner.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/SubtaskScheduler.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/SubtaskTransitions.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/SubtaskInputs.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/SubtaskSweep.java` | 신규 |
| `backend/docs/adr/ADR-20261204-subtask-scheduling.md` | 신규 |
| `docs/adr/INDEX.md` | 수정 |
| `backend/src/test/java/com/bifos/assistant/orchestration/SubtaskSchedulerTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/orchestration/SubtaskChainTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/orchestration/application/SubtaskOrderTest.java` | 신규 |
| `docs/features/agent/multi-task-card/design.md` | 수정(위임 키 모양) |
