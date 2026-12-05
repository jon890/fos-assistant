# Phase 02. MCP 도구 agent_report 와 실행 기록에서 빼기

**Execution profile**: standard

## 목표

맡은 에이전트가 일을 끝내거나 멈추기 직전에 부를 MCP 도구 `agent_report` 를 열고, 그 인자와 결과가 실행 기록에 남지 않게 한다. 하위 작업을 시작할 때의 입력에 보고를 부르라는 안내를 붙인다.

**범위 외**: 카드 응답에 보고를 넣는 일(phase 3). 저장과 가림은 phase 1 의 `Subtasks.recordReport` 와 `SubtaskReportRules` 가 한다.

## 컨텍스트

**요구사항**: REQ11, REQ12

**근거 문서**: `docs/features/agent/multi-task-card/spec.md` 의 REQ11, REQ12, DECISION39, DECISION44, DECISION47, DECISION51, DECISION55, `docs/features/agent/multi-task-card/design.md` 의 "맡은 에이전트의 결과 보고(PR2)" 와 DECISION19, DECISION20

- 도구 이름과 처리는 `backend/src/main/java/com/bifos/assistant/mcp/presentation/McpController.java` 의 `handlers()` 한 곳에 둔다. 인자 모양 검사는 presentation(`McpWorkCalls` 가 본보기), 뜻 검사와 답은 application(`McpWorkTools` 가 본보기)이다. 실패 답은 `McpToolService.jsonFailure`, 성공은 `McpToolService.success` 다.
- 도구 목록은 `mcp/application/McpToolCatalog.java` 가 모으고, `allowRuntimeContext` 가 `additionalProperties` 를 뗀다.
- 실행 기록에서 내용을 빼는 도구 이름은 `runtime/domain/WithheldToolContent.java` 한 곳에 둔다. 사건 스트림 `hermes/infra/HermesRunEventStream.java` 의 할 일과 기억 도구 분기(`remembers`)가 시작과 끝의 `detail` 을 버리고, `withholdsErrorText` 가 오류 글을 버린다. `HermesRunEventStream` 은 기준 목록의 상한이 502줄이고 지금 495줄이라 한 줄만 더한다.
- 하위 작업 시작 입력은 `orchestration/application/SubtaskRunner.java` 의 `compose` 다. 이어 가는 입력(`resumeInput`)에는 붙이지 않는다. 같은 session 이라 앞 안내가 남아 있다.

## 의도 메모

- 인자는 설계의 표 그대로다: `kind`(선택, 여섯 코드), `basis`(선택), `summary`(필수), `fields`(선택, 칸마다 `name`, `before`, `after`, `state`, `wait_label`, `sensitive`), `next_action`(`label`, `url`), `view`(`site`, `url`). 모르는 키나 틀린 타입은 JSON-RPC 인자 오류이고, 값의 뜻(모르는 `state`, 칸 13개)은 도구 결과의 거절이다. 모르는 `kind` 는 거절하지 않고 비운다(스펙 DECISION39).
- 손자와 일이 아닌 실행의 호출은 "결과는 답 글로 돌려준다" 로 거절한다. 오류 코드는 `NOT_ALLOWED` 다.
- Hermes 내장 하위 에이전트는 자기 session 이 하위 작업 실행에 묶여(`SessionOwnerResolver`, `SubagentSessionRegistrar`) 같은 실행으로 풀린다. 그 호출이 보고를 덮지 않게 `caller.context().sessionId()` 가 `rootSessionId()` 와 같을 때만 저장하고, 다르면 `NOT_ALLOWED` 다(스펙 DECISION55 의 "다시 맡긴 에이전트는 보고를 남기지 못한다" 를 내장 하위 에이전트에도 적용한다).
- 도구 목록은 비서를 포함한 모든 profile 에 보인다. 설명 첫 문장에 "다른 에이전트가 맡긴 일을 하는 중일 때만 부른다" 를 둔다.
- `kind` 는 스키마에 `enum` 을 두지 않고 설명에 여섯 코드를 적는다. 스키마 `enum` 이면 모르는 값을 Hermes 가 거절해, 모르는 값은 비운다는 스펙 DECISION39 와 어긋난다. `state` 는 거절하는 값이라 `enum` 을 둔다.
- 도구 설명에 넣을 것: 일을 끝내기 직전과 승인, 질문, 로그인으로 멈추기 직전에 한 번 부른다. 새 보고가 앞 보고를 바꾼다. 비밀값이나 개인 식별 값이 든 칸은 `sensitive` 를 참으로 두고 전과 후를 비운다. 일 종류는 여섯 코드에서 고르고 모르면 비운다. 주소는 https 만 쓴다. 바꾼 칸이 없는 조사 일은 `summary` 만 보낸다.

## 작업 항목

### 1. `backend/src/main/java/com/bifos/assistant/mcp/presentation/McpReportCalls.java`(신규)

`@Component`. `Map<String, Object> report(McpCaller caller, JsonNode id, JsonNode arguments)`. 키 집합과 타입을 확인해 모델이 보낸 값 그대로의 `SubtaskReport` 를 만든다(`fields` 는 배열 50개까지 받고 개수 상한은 서비스가 거절). 틀리면 `invalidParams(id, INVALID_ARGUMENTS)`.

### 2. `backend/src/main/java/com/bifos/assistant/mcp/application/McpReportTool.java`(신규)

`NAME = "agent_report"`, `static Map<String, Object> definition()`(`kind` 는 설명에만 여섯 코드, `state` 는 `enum` 세 값, `additionalProperties: false`), `Map<String, Object> report(McpCaller caller, SubtaskReport raw)` 이 session 조건(의도 메모)을 본 뒤 `Subtasks.recordReport(caller.user().id(), caller.originExecution().id(), raw)` 을 불러 `SAVED` 면 `{"saved": true}`, `NOT_SUBTASK` 면 `NOT_ALLOWED`, `INVALID` 면 `INVALID_REPORT` 거절과 다음 할 일 글을 돌려준다.

### 3. `backend/src/main/java/com/bifos/assistant/mcp/presentation/McpController.java` 와 `backend/src/main/java/com/bifos/assistant/mcp/application/McpToolCatalog.java`

`handlers()` 에 `Map.entry(McpReportTool.NAME, (caller, id, args) -> reportCalls.report(caller, id, args))` 와 필드를 더하고, 목록에 `McpReportTool.definition()` 을 맡기기 도구 뒤에 더한다.

### 4. `backend/src/main/java/com/bifos/assistant/runtime/domain/WithheldToolContent.java` 와 `backend/src/main/java/com/bifos/assistant/hermes/infra/HermesRunEventStream.java`

- `REPORT_TOOLS = List.of("agent_report")` 과 `static boolean report(String toolName)`(이름 판정은 `named()` 로 접두어 붙은 이름도 받는다)를 더하고 `withholdsErrorText` 에 넣는다
- 사건 스트림의 `remembers(toolName)` 조건 줄에 `|| WithheldToolContent.report(toolName)` 를 더한다(한 줄)

### 5. `backend/src/main/java/com/bifos/assistant/orchestration/application/SubtaskRunner.java`

`compose` 끝에 `REPORT_NOTE` 를 붙인다. 앞 결과가 없는 하위 작업도 붙인다. 글은 의도 메모의 도구 설명 요약 두 문장이다.

### 6. `web/src/lib/tool-label.ts` 와 `web/src/lib/tool-kind.ts`

작업 과정 줄의 이름표를 더한다: `agent_report: { running: "결과를 정리하고 있어요", done: "결과를 정리했어요" }`, `agents` 묶음에 `"agent_report"`.

### 7. 테스트

- `backend/src/test/java/com/bifos/assistant/mcp/McpReportToolTest.java`(신규, `@BackendIntegrationTest`, 실제 `/mcp` 호출): `McpWorkToolsTest` 의 준비(`McpCallSigner`, 하위 작업 실행을 `subtask_id` 로 붙이기)를 따른다
  - 하위 작업 자신의 실행이 부르면 `saved` 이고 줄의 보고가 바뀐다. 다시 부르면 새 값이다
  - 손자(같은 `subtask_id`, 지금 실행이 아님), 사람 turn 의 루트, 하위 작업 실행에 묶인 내장 하위 에이전트 session(`session_id` 가 루트와 다름)이 부르면 `NOT_ALLOWED` 이고 저장되지 않는다
  - 모르는 `state` 는 `INVALID_REPORT`, 모르는 키는 JSON-RPC 인자 오류다
- `backend/src/test/java/com/bifos/assistant/hermes/infra/HermesRunEventStreamTest.java`: `agent_report` 의 `tool.started` 와 `tool.completed` 사건이 `detail` 없이 남는다
- `backend/src/test/java/com/bifos/assistant/runtime/domain/ToolDetailRedactorTest.java`: 접두어가 붙은 `mcp__fos_assistant__agent_report` 의 오류 글이 가려진다
- `backend/src/test/java/com/bifos/assistant/mcp/McpMemoryToolTest.java`: `tools/list` 이름 목록 단언에 `agent_report` 를 넣는다
- `backend/src/test/java/com/bifos/assistant/mcp/application/McpToolCatalogTest.java`: 이름 목록에 `agent_report` 를 넣는다
- `web/test/unit/tool-label.test.ts`, `test/repo/tool-label-coverage.test.ts` 가 새 이름표로 통과한다
- `backend/src/test/java/com/bifos/assistant/mcp/McpCallerInvariantTest.java`: 도구마다의 인자 표에 `agent_report` 를 넣는다
- `backend/src/test/java/com/bifos/assistant/orchestration/SubtaskChainTest.java`: 가짜 Hermes 가 받은 하위 작업 입력에 보고 안내가 있다. 앞 결과 넘기기 단언은 그대로 통과한다

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests '*McpReportToolTest' --tests '*HermesRunEventStreamTest' --tests '*McpToolCatalogTest' --tests '*McpCallerInvariantTest' --tests '*SubtaskChainTest' --tests '*McpWorkToolsTest' --tests '*McpMemoryToolTest' --tests '*ToolDetailRedactorTest'
cd web && pnpm exec tsc --noEmit && node --test test/unit/tool-label.test.ts test/unit/tool-kind.test.ts
node --test test/repo/tool-label-coverage.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/mcp/presentation/McpReportCalls.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpReportTool.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/mcp/presentation/McpController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpToolCatalog.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/runtime/domain/WithheldToolContent.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/hermes/infra/HermesRunEventStream.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/SubtaskRunner.java` | 수정 |
| `web/src/lib/tool-label.ts` | 수정 |
| `web/src/lib/tool-kind.ts` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/McpReportToolTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/hermes/infra/HermesRunEventStreamTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/application/McpToolCatalogTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/McpCallerInvariantTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/orchestration/SubtaskChainTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/runtime/domain/ToolDetailRedactorTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/McpMemoryToolTest.java` | 수정 |
