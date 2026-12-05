# Phase 01. 손자 이어 가기

**Execution profile**: standard

## 목표

답했지만 아직 이어 가지 않은 손자 질문이 있으면 다음 시도가 손자 session 으로 손자 에이전트를 돌리고, 그 결과를 하위 작업 자신의 다음 시도 입력으로 넘긴다.

손자 실행 줄이 부모의 `subtask_id` 를 사용자 잠금 안에서 다시 읽어 적고, 시작하는 중인 하위 작업의 첫 실행(손자 이어 가기)은 그 하위 작업이 쥔 자리를 쓰게 한다.

**범위 외**: 올린 일 안의 부모 없는 손자 이어 가기(PR5), 도구 `ask_user`(PR4), 화면(PR3).

## 컨텍스트

**요구사항**: REQ3, REQ4

**근거 문서**: `docs/features/agent/delegated-ask/design.md` 의 "손자의 질문", `docs/features/agent/multi-task-card/design.md` 의 "멈춤과 조용한 이어 가기"

- PR1 이 `DelegatedAsks.merge` 로 손자의 열린 질문도 멈춤으로 본다. 입력(`resumeInput`)은 하위 작업 자신의 질문만 넣는다.
- 자기 실행 판정은 `SubtaskExecutionRepository.findLastSucceededOwn`(부모가 하위 작업 밖)이다. 손자 이어 가기의 부모는 물은 손자의 부모라 자기 실행으로 세지 않는다.
- `orchestration.application` 은 클래스 30 상한(rule-75)에 닿아 있다. 새 최상위 클래스를 두지 않고 `DelegatedAsks`, `SubtaskRunner`, `Subtasks` 와 저장소에 넣는다. 그래서 하위 기능 패키지 이동은 하지 않는다.

## 의도 메모

- 이어 가기에만 `CHILD` 자리를 주는 인자를 `ExecutionRecorder` 공개 API 에 더하는 안은 버린다. 부르는 길(`ChildExecutionRunner`, `AgentRunner`)을 모두 넓혀야 한다. 자리 판정을 "그 하위 작업이 쥔 자리를 쓰는가" 로 바꾸면 port 하나만 바뀐다.
- `ExecutionRecorder` 는 파일 길이 상한(500줄)까지 19줄 남았다. 늘리는 줄을 적게 바꾼다.
- 사용자 실행 한도는 손자 이어 가기를 손자 종류(남겨 둘 자리를 지킴)로 받는다. 자기 실행보다 먼저 거절되고 다시 줄 설 수 있는 차이를 받아들인다.
- 대상을 줄 칸에 적지 않고 질문과 실행 줄에서 계산한다(설계 DECISION5).
- 이어 갔는지는 "그 손자 session 으로 답한 뒤 시작해 `HERMES_BUSY` 가 아닌 결과로 끝났거나 도는 실행이 있다" 다. 바빠 받지 못한 시도는 세지 않아 다음 차례에 같은 session 으로 답을 다시 보낸다.

## 작업 항목

### 0-1. `SubtaskSlots.full(Long userId, Long subtaskId)`

port 를 바꾸고 `Subtasks` 가 구현한다. 그 하위 작업이 `RUNNING` 이고 `subtaskExecutions.countRunning(subtaskId) == 0` 이면 거짓, 아니면 `used(userId) >= max()`.

### 0-2. `ExecutionRecorder.record`

admit 의 create 안에서 `parentExecutionId` 가 있으면 `findSubtaskId` 를 다시 읽어 `inSubtask` 에 쓴다. 자리 판정(`subtaskSlotsFull`)도 같은 잠금 안에서 그 값으로 묻는다.

### 0-3. 기존 손자 테스트

`SubtaskSchedulerTest` 의 기존 손자 테스트(`grandchildTakesSubtaskSlotAndDelaysItsParent`, `grandchildIsBusyWhenFourRun`)가 그대로 통과한다. 이어 가기의 자리는 아래 6 의 통합 테스트가 본다.


### 1. 저장소

- `DelegatedAskRow` 와 두 조회에 `hermesSessionId`, `parentExecutionId` 를 더한다.
- `SubtaskExecutionRepository.countResumedSince(subtaskId, sessionId, since)`: 그 하위 작업에서 그 session 으로 `since` 이후 시작했고 `HERMES_BUSY` 실패가 아닌 실행 수.
- `SubtaskExecutionRepository.findGrandchildResumesSince(subtaskId, since)`: 부모가 같은 하위 작업 안이고 `since` 뒤에 시작해 `SUCCEEDED` 나 `HERMES_BUSY` 가 아닌 `FAILED` 로 끝났으며, 같은 session 의 앞 실행이 질문을 올리고 그 실행 시작 전에 답을 받은 실행.

### 2. `DelegatedAsks`

- `nextGrandchild(subtask)`: 지금 지시의 손자 질문 가운데 답했고 이어 가지 않은 것, 먼저 답한 순.
- `grandchildInput(row)`: 그 질문의 답 글만(머리, 답 줄, 기억 안내).

### 3. `SubtaskRunner`

- 시작할 때 `nextGrandchild` 가 있으면 물은 손자 실행의 에이전트, 그 실행의 `hermes_session_id` 두 칸, 그 실행의 부모를 부모로 `run` 한다. 입력은 `grandchildInput`. session 교체 콜백은 줄의 session 을 바꾸지 않는다.
- 자신이 대상이면 지금 입력 뒤에 `findGrandchildResumesSince(subtask, since)` 마다 "맡긴 실행(<에이전트 이름>)이 답을 받아 이어 간 결과" 와 `ExternalData` 로 감싼 결과, 실패면 "맡긴 실행(<에이전트 이름>)이 이어 가다 실패했다" 를 붙인다.

### 4. `Subtasks.settleRunning`

- 지금 실행이 하위 작업 자신의 실행이 아니면(손자 이어 가기) `SUCCEEDED` 와 `HERMES_BUSY` 가 아닌 `FAILED` 는 막는 기다림이 있으면 `PAUSED`, 없으면 `WAITING`(`requeue`). `HERMES_BUSY` 와 `CANCELLED` 는 지금 그대로다.
- 자신의 실행이 `SUCCEEDED` 인데 `nextGrandchild` 가 있으면 `WAITING`.

### 5. 문서

- `docs/features/agent/multi-task-card/design.md` 의 "멈춤과 조용한 이어 가기" 에 다음 시도의 대상과 손자 이어 가기 전이 줄을 더한다.
- `docs/features/agent/delegated-ask/README.md` 에 PR2 범위를 적는다.

### 6. 테스트 `DelegatedAskGrandchildTest`

- 손자가 묻고 부모가 끝나면 `PAUSED`, 답하면 손자 session 에 답 줄만 가고, 그 뒤 부모 session 이 손자 결과를 받아 돌고 하위 작업은 부모 실행으로 `SUCCEEDED` 다. 카드의 질문 `agent` 는 손자 에이전트다.
- 두 손자가 물으면 하나만 답해서는 다시 돌지 않고, 둘 다 답하면 먼저 답한 손자부터 차례로 이어 간 뒤 부모가 둘의 결과를 받는다.
- 손자 이어 가기의 첫 시도가 `HERMES_BUSY` 로 끝나면 다음 시도도 같은 손자 session 에 답을 보낸다.
- 손자 이어 가기가 실패하면 부모 입력에 실패 글이 들어간다.

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ3 | 하위 작업 하나인 일, 그 실행이 맡긴 손자 | 손자 실행에 질문을 열고 손자와 부모를 끝낸 뒤 카드를 읽는다 | 줄이 확인 필요(`PAUSED`), 카드의 질문 `agent` 가 손자 에이전트 | 통합 테스트(대역 Hermes, H2) `DelegatedAskGrandchildTest` | worker | 없음 | PR 전 |
| REQ4 | 위와 같다 | 답 API 로 답한다 | 손자 session 이 답 줄만 받고, 부모 session 이 손자 결과를 받아 돌며, 하위 작업이 부모 실행으로 끝나고 대화 메시지가 늘지 않는다 | 같은 테스트 | worker | 없음 | PR 전 |
| REQ4 | 손자 둘이 묻는다 | 하나만 답한 뒤, 둘 다 답한다 | 하나만 답하면 멈춤 유지, 둘 다 답하면 먼저 답한 순으로 손자를 이어 간 뒤 부모가 돈다 | 같은 테스트 | worker | 없음 | PR 전 |
| REQ3 | 손자 이어 가기 첫 시도에 대역 Hermes 가 바쁨 | 답한 뒤 훑기를 부른다 | 같은 손자 session 으로 답을 다시 보낸다 | 같은 테스트 | worker | 없음 | PR 전 |
| REQ4 | 손자 이어 가기가 실패한다 | 답한 뒤 끝을 기다린다 | 하위 작업은 실패하지 않고 부모 입력에 실패 글이 들어간다 | 같은 테스트 | worker | 없음 | PR 전 |
| REQ4 | 부모가 도는 동안 손자가 묻고 끝난다 | 부모가 끝나기 전에 답한다 | 멈추지 않고 손자, 부모 순으로 이어 간다 | 같은 테스트 | worker | 없음 | PR 전 |
| REQ3 | 하위 작업 자리 2, 다른 일이 자리 하나를 쥔다 | 멈춘 줄의 손자 질문에 답한다 | 손자 이어 가기가 거절되지 않고 돈다 | 같은 테스트 | worker | 없음 | PR 전 |
| REQ3 | 이어 간 손자가 다시 묻는다 | 두 질문에 차례로 답한다 | 다시 멈췄다가 같은 손자 session 이 한 번 더 이어 가고, 부모는 다시 물은 실행의 반쯤 쓴 답을 받지 않는다 | 같은 테스트 | worker | 없음 | PR 전 |

## 검증

```bash
cd backend && ./gradlew test --tests 'com.bifos.assistant.orchestration.DelegatedAsk*' --tests 'com.bifos.assistant.orchestration.Subtask*' --tests 'com.bifos.assistant.usage.UserExecutionLimiterTest'
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/usage/execution/application/port/SubtaskSlots.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/application/ExecutionRecorder.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/infra/DelegatedAskRow.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/infra/DelegatedAskRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/infra/SubtaskExecutionRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/DelegatedAsks.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/SubtaskRunner.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/Subtasks.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/orchestration/DelegatedAskGrandchildTest.java` | 신규 |
| `docs/features/agent/multi-task-card/design.md` | 수정 |
| `docs/features/agent/delegated-ask/README.md` | 수정 |
