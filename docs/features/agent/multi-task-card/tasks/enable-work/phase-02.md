# Phase 02. 일을 만들고 더하고 바꾸는 orchestration 서비스

**Execution profile**: standard

## 목표

비서가 넘긴 하위 작업 목록을 검사해 새 일로 저장하거나, 열린 일에 더하거나, `replaces` 의 하위 작업과 그 뒤를 그만두고 같은 트랜잭션에서 더하는 서비스를 만든다.
하위 작업 실행이 압축으로 Hermes session 을 바꿔 오면 그 하위 작업의 `runtime_session_id` 를 바꾼다. `/` 스킬처럼 맡긴 답이 없는 일의 하위 작업은 부모 없는 실행으로 돌고 첫 실행을 질문에 연결한다.

**범위 외**: MCP 도구 인자와 응답(phase 03), `/` 스킬 맡기기 API 를 일로 바꾸기(phase 04).

## 컨텍스트

**요구사항**: REQ1, REQ7

**근거 문서**: `docs/features/agent/multi-task-card/design.md` 의 "맡기는 도구", "그만두기", "하위 작업 줄"

- 저장은 `Subtasks.save` 와 `insert` 가 한다. `after` 는 같은 요청의 앞 순번만 받는다(`requireOrdered`).
- 그만두기는 `SubtaskScheduler.stop` 이 잠금 안 전이(`Subtasks.stop`) 뒤 잠금 밖에서 `SubtaskWaits.close` 와 `AgentDelegationService.stopSubtree` 를 부른다.
- 줄 상태 전이는 사용자 잠금 안 조건부 update 다(rule-68).
- 실행 결과의 session 은 `AgentRunner` 가 돌려주는 `AgentRun.sessionId()` 에 있고 `ChildExecutionRunner.delegate` 가 버린다.

## 의도 메모

- 검사(키 중복, 없는 `after`, 순환, 8개 상한, 마무리한 일, 다른 대화의 번호)는 모두 저장 전에 하고, 어기면 아무것도 저장하지 않는다. 다른 사용자나 다른 대화의 번호는 없는 번호와 같은 거절이다(rule-49).
- `after` 는 같은 요청의 `key`(문자열)와 같은 일의 그만두지 않은 하위 작업 번호(정수)를 함께 받는다. 위상 정렬로 순서를 정해 `NewSubtask` 에 넘긴다. 순환은 이 일의 줄과 이 요청의 줄을 함께 본다.
- 사용자 결정(2026-12-04, 스펙 DECISION32): `replaces` 는 단계마다의 칸이고, 사람이 고쳐 달라고 한 하위 작업을 끝났어도 새 지시로 같은 자리에서 다시 한다. 그 뒤에 이어지는 줄도 함께 다시 한다. 줄을 그만두고 새로 더하지 않는다. 다시 하는 줄은 줄 선 시각(`queued_at`)을 새로 적어 그 앞의 실행을 옛 지시의 것으로 보고, 마지막 결과 답에는 새 결과만 쓰인다.
- 더하기와 다시 하기는 같은 사용자 잠금, 같은 트랜잭션이라 그 사이 일이 마무리되지 않는다. 승인한 실행이 도는 하위 작업을 바꾸려 하면 아무것도 바꾸지 않고 거절한다.
- 같은 요청이 다시 오면(`create_key` 의 첫 줄이 있으면) 먼저 저장된 일을 돌려준다. 키 뒷자리는 요청 안 순번이다.
- 다시 줄 선 줄은 옛 실행이 멈출 때까지 차례 정하기가 시작하지 않는다(같은 session 에 두 실행이 돌지 않게).
- session 은 실행이 끝날 때 끝 사건(`DelegationFinished`)보다 먼저 적는다. 그래야 이어서 다시 실행하는 시도가 새 session 을 읽는다. 대역 Hermes 는 실제처럼 받은 session 을 돌려준다(rule-64).
- `orchestration.application` 직하 클래스 상한(30, rule-70 의 크기 규칙)에 닿아, 한 시도의 입력 만들기는 `SubtaskRunner` 에, 결과 글 만들기(`SubtaskResults`)는 `WorkViews` 에, 고치기는 `WorkDelegations` 에 둔다.

## 작업 항목

### 1. `WorkDelegations` 신규와 결과 dto

`backend/src/main/java/com/bifos/assistant/orchestration/application/WorkDelegations.java`

- `kindOf(origin)` 가 일을 만드는 실행(`WorkOrigin.WORK`), 하위 작업 안(`INSIDE_SUBTASK`), 그 밖(`PLAIN`)을 가린다.
- `create(user, origin, createKey, List<WorkStep> steps, Long workId)` 와 `createSingle(user, origin, createKey, agentCode, task)`.
- `WorkStep(key, name, agentCode, task, afterKeys, afterSubtasks, replaces)`, 결과 `WorkCreated`, 잠금 안 결과 `WorkSaved`, 다시 하기 `SubtaskRedo`, 실행 종류 `WorkOrigin` 을 `application/dto/` 에 둔다.
- 에이전트는 `ChildExecutionRunner.startableAgent` 로 확인한다. 거절 코드는 `INVALID_STEPS`, `TOO_MANY_STEPS`, `AGENT_UNAVAILABLE`, `AGENT_DISABLED`, `WORK_FINISHED`, `NOT_FOUND`, `APPROVED_RUNNING`, `NOT_ALLOWED` 이다.

### 2. 더하기와 다시 하기

`WorkDelegations` 의 잠금 안 고치기가 `Subtasks.insertRows` 로 새 줄을 더하고, `DelegatedSubtaskRepository.requeueAsNew` 와 `changeAgent`, `DelegatedSubtask.rewrite` 로 다시 하는 줄을 바꾼다. `Subtasks.resumeSince` 는 줄 선 시각 뒤의 실행만 본다. `SubtaskScheduler.cleanUpStopped` 가 잠금 밖에서 넘기기와 승인을 정리하고 도는 실행을 멈춘다. 차례 정하기는 도는 실행이 남은 줄을 건너뛴다.

### 3. session 바꾸기

`ChildExecutionRunner.delegate(..., RunSession, ...)` 가 `AgentRun` 을 돌려주고, `DelegationRuns.run` 과 `runUnparented` 가 끝 사건 전에 `Consumer<String> onSession` 을 부른다. `SubtaskRunner` 가 `Subtasks.replaceRuntimeSession` 조건부 update 로 보낼 session 만 바꾼다.

### 4. 맡긴 답이 없는 하위 작업의 실행

`SubtaskRunner.runSubtask` 가 `origin_execution_id` 가 비고 `question_message_id` 가 있는 줄을 session 을 받는 `runUnparented` 로 돌리고, 첫 실행을 `ExecutionQuestions.link` 로 질문에 연결한다.

### 5. 대역 Hermes

`SubtaskTestSupport` 의 대역 Hermes 가 받은 session 을 그대로 돌려준다.

### 6. 이 phase 를 검증하는 `WorkDelegationsTest`

`backend/src/test/java/com/bifos/assistant/orchestration/WorkDelegationsTest.java`(신규, `SubtaskTestSupport` 를 쓴다)

- 셋을 `after` 와 함께 맡기면 줄 셋과 `depends_on` 이 저장되고 같은 `createKey` 로 다시 부르면 같은 일이다.
- 9개, 순환, 없는 `key`, 겹치는 `key`, 다른 일이나 그만둔 하위 작업을 가리키는 `after`, 다른 대화의 `work_id` 는 아무것도 저장하지 않고 거절한다.
- 끝난 하위 작업을 `replaces` 로 고치면 같은 줄이 새 지시로 다시 돌고 뒤 줄도 새 결과로 다시 하며 그 사이 `work_finished_at` 이 적히지 않는다. 마무리한 일에 더하기는 `WORK_FINISHED` 다.
- 하위 작업의 실행이 맡기면 `NOT_ALLOWED` 다.
- 실행이 다른 session 을 돌려주면 `runtime_session_id` 만 바뀐다.

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests 'com.bifos.assistant.orchestration.WorkDelegationsTest' --tests 'com.bifos.assistant.orchestration.Subtask*' --tests 'com.bifos.assistant.orchestration.ChildExecutionRunnerTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/orchestration/application/WorkDelegations.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/dto/WorkStep.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/dto/WorkCreated.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/dto/WorkSaved.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/dto/SubtaskRedo.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/dto/WorkOrigin.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/dto/NewSubtask.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/Subtasks.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/SubtaskResults.java` | 삭제 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/WorkViews.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/WorkResultSource.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/SubtaskScheduler.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/SubtaskRunner.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/DelegationRuns.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/ChildExecutionRunner.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/domain/DelegatedSubtask.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/infra/DelegatedSubtaskRepository.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/orchestration/WorkDelegationsTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/orchestration/SubtaskTestSupport.java` | 수정 |
