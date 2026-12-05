# Phase 03. 일 이름과 카드 응답의 보고, 머리 값, 조작 수

**Execution profile**: standard

## 목표

`agent_delegate_steps` 가 선택 인자 `title` 을 받아 일 이름으로 저장하고, 카드 응답이 일 카드마다 일 이름, 맡긴 시각, 일부 끝남과 줄마다 보고, 조작 수를 낸다.

**범위 외**: 조작 목적(`purpose`)과 줄 읽기 API(index 의 `deferred`), 화면(PR2-2, PR2-3).

## 컨텍스트

**요구사항**: REQ11, REQ12, REQ13

**근거 문서**: `docs/features/agent/multi-task-card/spec.md` 의 REQ11, REQ13, DECISION45, DECISION49, DECISION53, DECISION56, DECISION58, `docs/features/agent/multi-task-card/design.md` 의 "맡은 에이전트의 결과 보고(PR2)" 의 "카드 응답에 더하는 칸" 과 DECISION23

- 맡기기 도구는 `mcp/application/McpWorkTools.java`(정의와 처리), `mcp/presentation/McpWorkCalls.java`(인자 모양) 다. 일 만들기는 `orchestration/application/WorkDelegations.java#create` 이고 새 일은 `SubtaskScheduler.create` 를 거쳐 `Subtasks.insertRows` 가 저장한다. 열린 일에 더하는 줄은 `WorkDelegations#edit` 안의 `store.insertRows` 가 저장한다.
- 카드 응답은 `connector/handoff/application/WorkTaskCards.java#card` 가 만들고, 줄 값은 `orchestration/application/WorkViews.java#views` 가 `WorkSubtaskView` 로 준다. 카드 칸은 `connector/handoff/application/dto/TaskCardView.java`, 줄 칸은 `SubtaskLineView.java` 다. 웹 파서는 모르는 칸을 버리므로 칸을 더해도 지금 화면이 깨지지 않는다.
- 지금 카드의 `startedAt` 은 첫 줄의 `queued_at` 이라 `replaces` 로 다시 줄 서면 바뀐다. 설계는 "일을 만든 시각" 이라 첫 줄의 `created_at`(`CreatedAtEntity`)으로 바꾼다.
- `WorkDelegations.java` 는 499줄이다. 파일 길이 상한 500을 넘지 않게 줄을 늘리지 않는다. `title` 은 `WorkStep` 이나 `NewSubtask` 의 칸으로 두지 않고 `create` 의 인자 하나로 받아, 새 일은 `scheduler.create(...)` 호출(지금 129줄)의 인자로, `SubtaskScheduler.create` 와 `Subtasks.create` 를 거쳐 phase 1 의 `insertRows` 인자 `workTitle` 로 넘긴다. 열린 일에 더하는 줄은 phase 1 이 이미 `texts.title(first)` 를 넘긴다.
- `TaskCardView` 에는 맡긴 일 카드용 `title` 이 이미 있다. 새 `workTitle` 은 큰 작업 카드의 일 이름이라고 두 칸에 주석으로 구분한다.

## 의도 메모

- `title` 은 새 일을 만들 때만 줄마다 적는다. `work_id` 로 열린 일에 더하는 줄은 첫 줄의 일 이름을 그대로 적는다(일의 값은 줄마다 같다, 설계 DECISION1). `work_id` 와 함께 온 `title` 은 무시한다. 길이는 `WorkDelegations.NAME_MAX_CHARS` 에서 자른다(`WorkStep.nameOf`).
- `partial` 은 카드 상태가 끝남이고, 상태가 `SUCCEEDED` 인 줄의 보고에 `applied` 가 아닌 칸이 하나라도 있을 때 참이다(스펙 DECISION49). 실패, 못 함, 그만둠인 줄의 보고는 세지 않는다.
- 조작 수는 그 하위 작업의 모든 실행(`agent_execution.subtask_id`, 손자 포함)의 `TOOL_COMPLETED` 사건 수다(스펙 DECISION58). 카드 응답은 웹이 되풀이해 읽으므로 카드마다가 아니라 `WorkTaskCards.build` 에서 대화의 모든 줄 번호로 한 번만 센다. `agent_report` 호출도 도구 사건이라 함께 센다.
- 카드의 줄 `report` 는 `SubtaskReport` 를 화면 칸으로 옮긴 view 다(`kind`, `basis`, `summary`, `fields`, `nextAction`, `view`). 가린 칸은 `before`, `after` 가 null 이고 `sensitive` 가 참이다. 보고를 부른 실행 번호와 시각은 카드에 내지 않는다.

## 작업 항목

### 1. `agent_delegate_steps` 의 `title`

- `McpWorkCalls`: `STEPS_FIELDS` 에 `title`, 선택 문자열로 확인하고 넘긴다
- `McpWorkTools.delegateSteps(..., String title)`, 정의에 `"title"`(`maxLength` 는 `WorkDelegations.NAME_MAX_CHARS`)과 설명 한 문장("여러 단계를 맡기면 카드 맨 위에 보일 일 이름을 title 에 준다")
- `WorkDelegations.create(..., String title)`: 새 일이면 자른 `title` 을 `scheduler.create` 의 인자로 넘긴다. 열린 일에 더하면 넘기지 않는다(`edit` 이 첫 줄의 일 이름을 쓴다). `createSingle` 은 null 을 넘긴다
- `SubtaskScheduler.create`, `Subtasks.create` 에 `String workTitle` 인자를 더해 `insertRows` 로 넘긴다

### 2. `orchestration/application/dto/WorkSubtaskView.java` 와 `WorkViews.java`

`WorkSubtaskView` 에 `Instant createdAt`, `String workTitle`, `SubtaskReport report` 를 더하고 `views` 가 `texts.title(row)`, `report(row).orElse(null)`(phase 1)로 채운다. 이 record 를 만드는 다른 곳을 `git grep -n "new WorkSubtaskView("` 로 찾아 맞춘다.

### 3. `usage/execution/infra/ExecutionStepRepository.java`(신규)

`Repository<ExecutionEvent, Long>`. native 쿼리 `countCompletedTools(Collection<Long> subtaskIds)` 는 `execution_event` 와 `agent_execution` 을 `execution_id` 로 이어 `subtask_id` 마다 `TOOL_COMPLETED` 수를 센다(projection `SubtaskStepCountRow(subtaskId, steps)`). 서비스 쪽 진입은 `usage/execution/application/ExecutionSteps.java`(신규)의 `Map<Long, Long> countsOf(Collection<Long> subtaskIds)` 다.

### 4. 카드 응답 칸

- `TaskCardView` 에 `String workTitle`, `boolean partial` 을 더한다(마지막 칸. 맡긴 일 카드 생성자와 `with...` 메서드가 그대로 넘긴다)
- `SubtaskLineView` 에 `SubtaskReportView report`, `long stepCount` 를 더한다
- `connector/handoff/application/dto/SubtaskReportView.java`(신규): `from(SubtaskReport)` 로 화면 칸만 옮긴다
- `WorkTaskCards#card`: `startedAt` 은 `first.createdAt()`, `workTitle` 은 줄이 둘 이상이면 `first.workTitle()`, 하나면 null(스펙 DECISION53, 설계 "카드 응답에 더하는 칸"). `partial` 은 의도 메모대로. `ExecutionSteps.countsOf` 는 `build` 에서 대화의 모든 줄 번호로 한 번 부르고 `card` 에 넘긴다

### 5. 테스트

- `backend/src/test/java/com/bifos/assistant/connector/handoff/WorkTaskCardsTest.java`: 보고가 있는 줄의 `report` 가 카드 응답에 보이고 가린 칸은 전후가 없다. 끝난 일에 `waiting` 칸이 남으면 `partial` 이 참, 모두 `applied` 면 거짓, 실패한 줄의 보고는 세지 않는다. `workTitle` 과 `startedAt`(첫 줄 생성 시각, 고친 뒤에도 같다). 보고 없이 도구 사건만 있는 줄은 `report` 가 없고 `stepCount` 만 있다. 손자의 도구 사건도 센다
- `backend/src/test/java/com/bifos/assistant/mcp/McpReportCardTest.java`(신규, `@BackendIntegrationTest`, 실제 `/mcp` 와 실제 HTTP `GET /api/v1/chat/conversations/{conversationId}/tasks`): 하위 작업 자신의 실행이 이메일, 카드 번호, `12,800원`, `2026-12-05`, `http://` 주소의 단추, 모르는 `kind` 를 넣어 `agent_report` 를 부른다. `/tasks` 응답 원문에 이메일과 카드 번호 글자가 없고, 금액과 날짜는 있고, `kind` 는 null 이고, 그 단추는 없다. 다시 부르면 응답의 보고가 바뀐다. 가림을 거치는 실제 길을 보려고 보고는 SQL 로 넣지 않는다
- `backend/src/test/java/com/bifos/assistant/orchestration/SubtaskReportResumeTest.java`(신규, `SubtaskPauseResumeTest` 의 준비를 따른다): 보고를 남기고 넘기기를 남긴 채 실행을 끝내 `PAUSED` 로 만들면 카드 줄에 멈출 때의 보고가 보인다. 넘기기를 닫아 새 실행이 붙은 뒤 그 실행이 부른 `agent_report` 가 저장되고 카드가 새 보고로 바뀐다. 옛 실행 번호로 부르면 `NOT_ALLOWED` 다
- `backend/src/test/java/com/bifos/assistant/mcp/McpWorkToolsTest.java`: `title` 을 준 `agent_delegate_steps` 의 일 카드에 일 이름이 보이고, `work_id` 로 더한 줄도 같은 이름이다. `title` 이 없는 하나인 일은 `workTitle` 이 비어 있다
- `backend/src/test/java/com/bifos/assistant/orchestration/WorkDelegationsTest.java`: `replaces` 로 끝난 줄을 다시 하면 그 줄과 뒤 줄의 보고가 비고, 일 이름은 그대로 읽힌다

## 구현 메모

- 조작 수는 새 저장소와 서비스 대신 카드 진행 한 줄을 이미 읽는 `ExecutionProgressRepository#countCompletedTools` 와 `ExecutionProgress#stepCounts` 에 두었다. 행 모양은 `usage/execution/infra/SubtaskStepCountRow.java` 다.
- `McpReportCardTest` 는 `McpReportToolTest#reportShowsMaskedOnCardOverHttp` 로, `SubtaskReportResumeTest` 는 `SubtaskPauseResumeTest#reportSurvivesPauseAndResumedRunReplacesIt` 로 같은 테스트 준비 안에 두었다. `replaces` 의 보고 비우기는 `McpWorkToolsTest#replacesRedoesSameLine` 이 본다.

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests '*WorkTaskCardsTest' --tests '*DelegatedTaskCardsTest' --tests '*McpWorkToolsTest' --tests '*McpWorkWaitTest' --tests '*WorkDelegationsTest' --tests '*SkillDelegation*' --tests '*McpReportCardTest' --tests '*SubtaskReportResumeTest' --tests '*SubtaskWorksTest' --tests '*SubtaskSchedulerTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/mcp/presentation/McpWorkCalls.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpWorkTools.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/WorkDelegations.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/SubtaskScheduler.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/Subtasks.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/dto/WorkSubtaskView.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/WorkViews.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/infra/ExecutionStepRepository.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/infra/SubtaskStepCountRow.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/application/ExecutionSteps.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/dto/TaskCardView.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/dto/SubtaskLineView.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/dto/SubtaskReportView.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/WorkTaskCards.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/handoff/WorkTaskCardsTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/McpWorkToolsTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/orchestration/WorkDelegationsTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/McpReportCardTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/orchestration/SubtaskReportResumeTest.java` | 신규 |
