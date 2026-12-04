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
- `after` 는 같은 요청의 `key`(문자열)와 같은 일의 그만두지 않은 하위 작업 번호(정수)를 함께 받는다. 위상 정렬로 순서를 정해 `NewSubtask` 에 넘긴다.
- `replaces` 의 하위 작업은 모두 같은 일이어야 한다. `work_id` 가 함께 오면 그 일과 같아야 한다.
- 그만두기와 더하기는 같은 사용자 잠금, 같은 트랜잭션이라 그 사이 일이 마무리되지 않는다. 승인한 실행이 도는 하위 작업을 바꾸려 하면 아무것도 바꾸지 않고 거절한다(설계 "그만두기" 의 답과 같다).
- 같은 요청이 다시 오면(`create_key` 의 첫 줄이 있으면) 다시 그만두지 않고 먼저 저장된 일을 돌려준다.
- session 은 실행이 끝날 때 끝 사건(`DelegationFinished`)보다 먼저 적는다. 그래야 이어서 다시 실행하는 시도가 새 session 을 읽는다.

## 작업 항목

### 1. `WorkDelegations` 신규와 결과 dto

`backend/src/main/java/com/bifos/assistant/orchestration/application/WorkDelegations.java`

- `WorkCreated create(CurrentUser user, AgentExecution origin, String createKey, List<WorkStep> steps, Long workId, List<Long> replaces)` 와 `WorkCreated createSingle(CurrentUser user, AgentExecution origin, String createKey, String agentCode, String task)`
- `WorkStep(String key, String name, String agentCode, String task, List<String> afterKeys, List<Long> afterSubtasks)` 를 `application/dto/WorkStep.java` 에, 결과 `WorkCreated`(일 번호, 하위 작업 번호 목록, 실패 코드와 고칠 방법 글)를 `application/dto/WorkCreated.java` 에 둔다.
- 에이전트는 `ChildExecutionRunner.startableAgent` 로 확인한다. 거절 코드는 `INVALID_STEPS`, `AGENT_UNAVAILABLE`, `AGENT_DISABLED`, `TOO_MANY_STEPS`, `WORK_FINISHED`, `NOT_FOUND`, `APPROVED_RUNNING` 이다.

### 2. `Subtasks` 의 더하기와 바꾸기

`Subtasks.save` 가 기존 일에 더하기(`workId`)와 `replaces` 그만두기를 한 잠금, 한 트랜잭션에서 하도록 넓힌다. 더한 줄의 `seq` 는 그 일의 마지막 순번 뒤, `origin_execution_id` 와 `question_message_id` 는 첫 줄 값이다. `after` 의 기존 번호를 `depends_on` 에 함께 적는다. 그만둔 줄과 도는 실행 번호를 돌려주어 부르는 쪽이 잠금 밖에서 정리하게 한다.

### 3. `SubtaskScheduler` 의 정리 공유

그만둔 뒤 정리(`closeWaits`, `stopSubtree`)를 `replaces` 도 쓰게 package 메서드로 연다. 더한 뒤 `schedule(userId)` 를 부른다.

### 4. session 바꾸기

`ChildExecutionRunner.delegate(..., RunSession, ...)` 가 `AgentRun` 의 session 을 함께 돌려주게 하고, session 을 받는 `DelegationRuns.run` 이 끝 사건 전에 `Consumer<String> onSession` 을 부르게 한다. `SubtaskRunner` 가 받은 값이 줄의 `runtime_session_id` 와 다르면 `DelegatedSubtaskRepository.replaceRuntimeSession(id, old, new)` 조건부 update 로 바꾼다. `correlation_session_id` 는 바꾸지 않는다.

### 5. 맡긴 답이 없는 하위 작업의 실행

`SubtaskRunner.runSubtask` 가 `origin_execution_id` 가 비고 `question_message_id` 가 있는 줄을 session 을 받는 `DelegationRuns.runUnparented` 로 돌리고, 실행 줄이 생기면 `ExecutionQuestions.link` 로 질문에 연결한다. 질문 연결은 첫 실행만이고 이미 연결된 질문이면 건너뛴다.

### 6. 이 phase 를 검증하는 `WorkDelegationsTest`

`backend/src/test/java/com/bifos/assistant/orchestration/WorkDelegationsTest.java`(신규, `SubtaskTestSupport` 를 쓴다)

- 셋을 `after` 와 함께 맡기면 줄 셋과 `depends_on` 이 저장되고 같은 `createKey` 로 다시 부르면 같은 일이다.
- 9개, 순환, 없는 `key`, 겹치는 `key`, 다른 일이나 그만둔 하위 작업을 가리키는 `after`, 다른 대화의 `work_id` 는 아무것도 저장하지 않고 거절한다.
- `replaces` 가 그 줄과 뒤의 줄을 `STOPPED` 로 바꾸고 같은 일에 새 줄을 더하며 그 사이 `work_finished_at` 이 적히지 않는다. 마무리한 일에 더하기는 `WORK_FINISHED` 다. 승인한 실행이 도는 줄을 바꾸려 하면 `APPROVED_RUNNING` 이고 아무것도 바뀌지 않는다.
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
| `backend/src/main/java/com/bifos/assistant/orchestration/application/dto/NewSubtask.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/dto/StoppedSubtasks.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/Subtasks.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/SubtaskScheduler.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/SubtaskRunner.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/DelegationRuns.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/ChildExecutionRunner.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/domain/DelegatedSubtask.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/infra/DelegatedSubtaskRepository.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/orchestration/WorkDelegationsTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/orchestration/*.java` | 수정 |
