# Phase 03. 맡기기 도구가 일을 만들고 맡긴 답이 일 단위로 기다린다

**Execution profile**: standard

## 목표

MCP 도구 `agent_delegate_steps` 를 새로 두고, 사람의 turn 과 결과 답 자동 turn 의 루트가 부른 `agent_delegate` 가 하위 작업 하나인 일을 만들게 한다. `agent_status` 는 `work_id` 나 인자 없음, `agent_stop` 은 `subtask_id` 를 받는다. 맡긴 답 안의 기다림은 일 전체가 끝나거나 하나라도 사람 손을 기다릴 때까지다.

**범위 외**: `/` 스킬 맡기기(phase 04), 문서(phase 05).

## 컨텍스트

**요구사항**: REQ1, REQ6, REQ7

**근거 문서**: `docs/features/agent/multi-task-card/design.md` 의 "맡기는 도구", "일 하나의 결과 답", `backend/docs/adr/ADR-20261121-delegate-wait.md`

- 도구 처리는 `McpController` 의 `handlers()` 가 이름으로 나눈다. `McpController`(488줄), `McpToolService`(490줄)는 상한에 가까워 일 도구는 새 클래스 둘로 나눈다(설계 "책임과 경계" 의 `mcp`).
- 먼저 살펴보기 트리는 `CHECK_TREE_TOOLS` 에 없는 도구를 거절한다. `agent_delegate_steps` 는 넣지 않는다.
- `fos-ctx` 는 `agent_` 로 시작하는 모든 도구에 서명을 붙이므로(`hermes/plugins/fos-ctx/hooks.py` 의 `REQUIRED_PREFIX`) Hermes 는 바꾸지 않는다.
- 일을 만드는 origin 은 부모가 없고(`parentExecutionId` 비어 있음) 위임 키가 없으며 사람이 없는 실행(`unattended`)이 아니고 먼저 살펴보기 트리가 아닌 대화 turn 의 루트다. 그 밖은 지금 위임 그대로다(설계 DECISION14). 하위 작업 안(`subtask_id` 가 있는 실행)의 `agent_delegate` 는 손자 위임이다.

## 의도 메모

- 일로 맡긴 `agent_delegate` 는 루트당 한도와 사용자 한도로 거절하지 않고 줄을 선다(스펙 DECISION23). 응답의 `execution_id` 는 하위 작업의 실행이 붙은 뒤에만 준다. 붙기를 제출 대기(`submit-timeout`)까지만 기다린다.
- 기다림이 일을 모두 받으면 `SubtaskExecutionRepository.markWorkDelivered` 의 조건부 update 로 가져가 자동 turn 이 열리지 않는다. 0줄이면 다른 쪽이 먼저 가져간 것이라 "결과는 따로 온다" 를 준다.
- 맡은 에이전트 가운데 맡긴 답과 같은 profile 이 있으면 지금처럼 기다리지 않는다.
- 일 결과의 답은 모두 `ExternalData` 로 감싼다. 결과 답 입력과 같은 보수적 규칙이다.
- 일 도구를 부르는 지금 테스트 가운데 위임 동작(깊이, 루트당 한도, 같은 호출, 제출 실패)을 보는 것은 origin 을 사람이 없는 실행으로 표시해 지금 위임 길을 그대로 본다.

## 작업 항목

### 1. `McpWorkTools` 신규

`backend/src/main/java/com/bifos/assistant/mcp/application/McpWorkTools.java`

- 도구 정의 넷(`agent_delegate`, `agent_delegate_steps`, `agent_status`, `agent_stop`)을 `definitions()` 로 낸다. `McpToolCatalog` 에서 옛 정의 셋을 옮긴다. 설명은 스펙 DECISION4, DECISION6 의 기준(결과가 하나로 모이는 일이 일 하나, 따로 보면 되는 일은 도구를 따로 부른다), `after` 쓰는 법, 8개 상한, `replaces` 와 인자 없는 `agent_status` 로 번호를 얻는 법을 담는다.
- `delegate`, `delegateSteps`, `status`, `stop` 이 origin 을 보고 일 길과 지금 길을 고른다. 지금 길은 `McpToolService` 의 기존 메서드를 부른다.
- 거절은 `ToolFailureText` 로 고칠 방법을 준다. 8개를 넘으면 "하위 작업을 더 크게 묶어 다시 나눈다", 하위 작업 안이면 "하위 작업 안에서는 agent_delegate 로 맡긴다", 마무리한 일이면 "work_id 없이 새 일로 맡긴다" 이다.

### 2. `McpWorkCalls` 신규와 `McpController` 수정

`backend/src/main/java/com/bifos/assistant/mcp/presentation/McpWorkCalls.java` 가 네 도구의 인자를 검사해 `McpWorkTools` 를 부른다. `steps` 는 1~8개 객체(`key`, `name`, `agent_code`, `task`, 선택 `after` 배열), 선택 `work_id` 정수, 선택 `replaces` 정수 배열이다. `agent_status` 는 `execution_id`(와 `wait_seconds`), `work_id`, 인자 없음 셋 가운데 하나, `agent_stop` 은 `execution_id` 나 `subtask_id` 하나다. `McpController` 의 옛 `agentStatus`, `agentStop`, `agentDelegate` 와 `onlyExecutionId` 를 지우고 handlers 가 `McpWorkCalls` 를 부른다. `McpDtos.AgentDelegateArguments` 는 그대로 쓴다.

### 3. `DelegationWaiter` 의 일 기다림

`awaitWork(AgentExecution origin, Long workId)` 를 더한다. 같은 예산(`remaining`)과 중지 표시를 쓰고 1초마다 줄을 다시 읽어, 모든 줄이 끝 상태거나 하나라도 `PAUSED` 나 `BROWSER_WAIT` 면 멈춘다. 결과는 `WorkWait`(`application/dto/WorkWait.java`, 줄 목록, 모두 끝남, 사람 손 기다림, 전함)다. 모두 끝났고 중지되지 않았으면 `markWorkDelivered` 로 가져간다.

### 4. 일의 조회와 그만두기

`WorkViews` 에 요청자의 그 대화의 일 줄(`work_id`)과 마무리하지 않은 일 목록을 더하고, 끝난 줄 결과 앞부분은 `SubtaskResults` 로 만든다. `agent_stop` 의 `subtask_id` 는 줄의 사용자와 대화가 origin 과 같을 때만 `SubtaskScheduler.stopSubtask` 를 부른다.

### 5. 도구 이름 판정

`McpCaptureJudge` 의 목록과 `AnswerQualityJudge` 의 위임 판정이 `agent_delegate_steps` 도 위임으로 본다.

### 6. 이 phase 를 검증하는 테스트

- `backend/src/test/java/com/bifos/assistant/mcp/McpWorkToolsTest.java`(신규, 실제 HTTP `/mcp`): 사람 turn 루트의 `agent_delegate_steps` 셋이 일 하나와 줄 셋이 되고 같은 호출이 다시 오면 같은 일이다. 9개와 순환은 거절하고 저장하지 않는다. 하위 작업 실행이 부른 `agent_delegate_steps` 는 거절된다. 사람 turn 루트의 `agent_delegate` 는 하위 작업 하나인 일이고 응답에 `work_id`, `subtask_id` 가 있다. 인자 없는 `agent_status` 가 이 대화의 마무리하지 않은 일을, `work_id` 가 줄마다 상태를 준다. 다른 대화의 `work_id`, `subtask_id` 는 없는 번호와 같은 응답이다. `agent_stop` 의 `subtask_id` 가 그 줄과 뒤 줄을 그만둔다. `replaces` 가 같은 일에 새 줄을 더한다.
- `backend/src/test/java/com/bifos/assistant/mcp/McpWorkWaitTest.java`(신규, 기다림 상한을 켠다): 일의 줄이 모두 기다림 안에 끝나면 도구 응답에 줄마다 결과가 있고 결과 답 자동 turn 이 열리지 않는다. 사람 손을 기다리는 줄이 생기면 기다림이 바로 끝나고 "카드에서 확인" 안내가 있다.
- `McpAgentToolsTest`, `McpDelegateWaitTest`, `McpDelegateUserMessageTest`, `McpToolCatalogTest`, `AnswerQualityJudgeTest` 를 새 동작에 맞춘다.

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests 'com.bifos.assistant.mcp.*' --tests 'com.bifos.assistant.orchestration.*' --tests 'com.bifos.assistant.quality.*' --tests 'com.bifos.assistant.chat.nextturn.*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpWorkTools.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/mcp/presentation/McpWorkCalls.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/mcp/presentation/McpController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/presentation/McpDtos.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpToolCatalog.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpToolService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpCaptureJudge.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/quality/application/AnswerQualityJudge.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/DelegationWaiter.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/dto/WorkWait.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/WorkViews.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/WorkDelegations.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/SubtaskScheduler.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/infra/DelegatedSubtaskRepository.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/McpWorkToolsTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/mcp/McpWorkWaitTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/mcp/**/*.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/quality/**/*.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/orchestration/*.java` | 수정 |
