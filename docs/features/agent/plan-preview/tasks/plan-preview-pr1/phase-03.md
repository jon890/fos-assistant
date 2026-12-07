# Phase 03. MCP 의 계획 인자와 도구 설명

**Execution profile**: standard

## 목표

`agent_delegate_steps` 가 `preview`, `questions`, `known`, `login_check`, 단계의 `summary` 를 받아 phase 02 의 계획 서비스로 넘기고, `agent_stop` 이 `work_id` 로 계획을 접게 한다. 설정 `assistant.delegation.plan-preview` 가 꺼져 있으면 도구 정의와 인자 해석이 지금과 같다.

**범위 외**: `agent_plan_start`(PR1-2), 품질 묶음 문항(PR2).

## 컨텍스트

**요구사항**: REQ1, REQ4, REQ8, REQ13

**근거 문서**: `docs/features/agent/plan-preview/design.md` 의 "계획 만들기", "계획 고치기", "접기", "비서가 직접 하던 일", "비서의 지시"

- 인자 해석은 `mcp/presentation/McpWorkCalls.java` 가, 도구 결과와 정의는 `mcp/application/McpWorkTools.java`(496줄)가 갖는다. `mcp/application` 은 클래스 수 상한(30)에 닿아 있어 새 도구 클래스는 `mcp.plan.application` 에 둔다(`mcp.browser.application` 선례).
- 도구 목록은 `McpToolCatalog` 가 `McpWorkTools.definitions(delegation)` 로 모은다. 계획 인자는 그 정의를 받아 고친 사본을 돌려주는 정적 메서드로 더한다. `McpWorkTools` 는 고치지 않는다.
- 거절 응답의 모양은 `McpWorkTools.refusal` 과 같게 `McpToolService.jsonFailure` 와 `ToolFailureText.alternative` 를 쓴다.

## 의도 메모

- 설정이 꺼져 있으면 `preview` 같은 새 인자는 지금처럼 모르는 인자라 JSON-RPC 인자 오류다. 서버를 먼저 배포해도 비서가 계획을 만들지 못한다(설계 DECISION8).
- 계획을 보인 응답은 기다리지 않는다. `work_id`, `status: PLANNED`, 단계마다 `subtask_id`, `note` 를 준다. note 는 "계획 카드를 보였다. 사용자가 카드의 이대로 시작을 누르면 시작된다. 시작했다고 말하지 말고 계획을 짧게 안내하고 답을 마친다" 다.
- 사람이 말로 시작하라고 하면 단추를 눌러 달라고 안내하라는 지시는 도구 설명에 둔다(REQ13). 시작을 받는 도구는 PR1-2 에서 생긴다.

## 작업 항목

### 1. `mcp/presentation/McpPlanCalls.java`

`McpWorkCalls.delegateSteps` 가 인자에 `preview` 가 있으면 이 클래스로 넘긴다. 설정이 꺼졌거나 모양이 틀리면 인자 오류다. 받는 칸: `preview`(참만), `steps`(단계마다 `key`, `name`, `summary`, `task`, 선택 `agent_code`, `after` 의 key 문자열), `work_id`, `title`, `questions`(`key`, `label`, `chips`), `known`(문자열 목록), `login_check`. `preview` 와 `replaces` 를 함께 주면 인자 오류다. `with_user_message` 는 계획에서 받지 않는다.

### 2. `McpWorkCalls.stop` 의 `work_id`

설정이 켜졌을 때 `work_id` 하나를 받으면 `McpPlanTools.stopWork` 로 넘긴다. 꺼졌으면 지금처럼 인자 오류다.

### 3. `mcp/plan/application/McpPlanTools.java`

- `delegateSteps(McpCaller caller, PlanDraft draft)`: `WorkPlanDrafts.create` 나 `edit` 을 부르고 위 응답이나 거절을 준다.
- `stopWork(McpCaller caller, Long workId)`: 일을 만드는 실행만 받는다. `SubtaskScheduler.stopWork` 하나를 부른다. 계획이면 phase 02 의 `Subtasks.stop` 이 잠금 안에서 접는다. 결과는 `work_id` 와 `result`(`STOPPED`, `ALREADY_ENDED`, `APPROVED_RUNNING`) 다. 요청자의 그 대화의 일이 아니면(`CONVERSATION_NOT_FOUND`) `NOT_FOUND` 다.
- 같은 호출을 알아보는 키는 `McpWorkTools.keyOf` 와 같은 값이어야 한다. `keyOf` 를 public static 으로 열어 함께 쓴다.
- `withPlanPreview(List<Map<String, Object>> definitions, DelegationProperties delegation)`: 설정이 켜졌으면 `agent_delegate_steps` 의 스키마에 새 칸을(단계 스키마는 `summary` 를 더하고 `agent_code` 를 `required` 에서 뺀다. 빼지 않으면 비서가 자기 code 를 몰라 REQ17 의 길로 들어가지 못한다), 설명에 "비서의 지시" 절의 다섯 줄을, `agent_delegate` 설명에 "사이트를 조작하거나 돈이 드는 일은 사람과 대화하는 중이면 agent_delegate 대신 agent_delegate_steps 의 preview 로 계획을 먼저 보인다" 를, `agent_stop` 에 `work_id` 를 더한 사본을 돌려준다. 꺼졌으면 받은 목록 그대로다.

### 4. `McpToolCatalog`

`McpWorkTools.definitions(delegation)` 을 `McpPlanTools.withPlanPreview(..., delegation)` 으로 감싼다.

### 5. `docs/features/agent/agent-skill/flow.md` 의 "다른 에이전트에게 맡기기"

`preview` 인자와 계획 고치기, `agent_stop` 의 `work_id`, 계획에 더하기와 `replaces` 거절을 한 단락으로 적고 설계를 가리킨다.

### 6. 테스트

- `backend/app/src/test/java/com/bifos/assistant/mcp/McpPlanToolsTest.java`(실제 HTTP MCP, `McpWorkToolsTest` 의 준비를 따른다, 설정을 켠 테스트 속성): 계획 응답이 `PLANNED` 와 note 를 주고 줄이 `PLANNED` 다. 질문 4개는 거절 결과다. 같은 `work_id` 로 고치면 같은 번호다. 계획에 `preview` 없는 `work_id` 더하기는 `PLAN_NOT_STARTED` 다. `agent_stop` 의 `work_id` 는 계획을 접는다. 인자 없는 `agent_status` 가 열린 계획을 `PLANNED` 로 준다.
- `backend/core/src/test/java/com/bifos/assistant/mcp/application/McpToolCatalogTest.java`: 설정이 꺼지면 `agent_delegate_steps` 스키마에 `preview` 가 없고 정의가 지금과 같다. 켜지면 `preview` 가 있고 단계의 `required` 에 `agent_code` 가 없으며 `summary` 칸이 있다.
- 설정이 꺼진 기본 환경에서 `preview` 를 보내면 인자 오류인 사례를 `McpWorkToolsTest` 에 하나 더한다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests 'com.bifos.assistant.mcp.application.McpToolCatalogTest' :app:test --tests 'com.bifos.assistant.mcp.McpPlanToolsTest' --tests 'com.bifos.assistant.mcp.McpWorkToolsTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/mcp/presentation/McpPlanCalls.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/presentation/McpWorkCalls.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/plan/application/McpPlanTools.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpToolCatalog.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpWorkTools.java` | 수정 (`keyOf` 공개) |
| `docs/features/agent/agent-skill/flow.md` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/mcp/McpPlanToolsTest.java` | 신규 |
| `backend/app/src/test/java/com/bifos/assistant/mcp/McpWorkToolsTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/application/McpToolCatalogTest.java` | 수정 |
