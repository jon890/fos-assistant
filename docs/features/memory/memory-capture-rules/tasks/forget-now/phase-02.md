# Phase 02. memory_forget 도구와 기록 연결

**Execution profile**: standard

## 목표

`memory_forget` 이 승인 카드 없이 phase 01 의 지우기 대기를 부르고, 기억 기록 API 가 "지웠어요" 줄과 되돌리기 가능 여부를 내며, 승인 카드 코드를 지운다.

**범위 외**: 지시문과 도구 설명 글(phase 03), 웹 화면(phase 04, PR1c).

## 컨텍스트

**요구사항**: REQ4, REQ6

**근거 문서**: `docs/features/memory/memory-capture-rules/design.md` 의 "바로 지우기와 되돌리기", "실패와 일관성", "책임과 경계"

- 도구 처리는 `McpController.forgetMemory` 가 인자를 보고 `McpMemoryForgetTool.forget` 을 부른다. 먼저 살펴보기 트리는 `MEMORY_WRITE_TOOLS` 판정이 이미 거절한다.
- 사람이 보낸 turn 의 질문 원문은 `TurnQuestions.questionOf(executionId, userId)` 가 낸다. 사람 없는 실행 판정은 `McpCaptureJudge.unattended` 와 같은 조건이다(맡긴 실행, 대화 밖 실행, 질문 없는 루트).
- 실행 사건에서 인자와 결과를 버리는 도구 목록은 `WithheldToolContent` 하나에 있고 `HermesRunEventStream` 이 쓴다.
- 기억 기록 API 는 `MemoryCaptureController`(`chat.turn.presentation`)와 `ChatDtos.MemoryCaptureView` 다.

## 의도 메모

- `ControlPlaneActions` 의 `MEMORY_FORGET` 정책, 화면 이름, 라벨은 남긴다. 지난 대화의 승인 카드가 카드로 보이게 하려는 것이고, 탭 열기와 닫기가 같은 방식으로 남아 있다. 처리(runner)와 카드 띄우기(requester)만 지운다.
- 관리자 감사 기록 테이블이 없어 관리자 확정은 확정한 수를 로그 줄로 남긴다. 테이블을 늘리지 않는다는 저장소 규칙을 따른다.
- 받는 조건이 어긋나면 지우지 않고 `isError` 와 까닭을 돌려준다. 내용은 결과에 넣지 않는다.

## 작업 항목

### 1. `McpMemoryForgetTool` 과 `McpController.forgetMemory`

- 인자: `memory_id`(필수 정수), `remaining_content`(선택 글, 2000자까지), `remaining_summary`(선택 글, 200자까지). 그 밖의 키는 인자 오류
- 받는 조건: origin 실행이 `parentExecutionId == null`, 대화가 있고, `TurnQuestions.questionOf` 가 있고, 그 질문에 `MemoryForgetIntent.present` 가 참이다. 아니면 지우지 않고 "사용자가 직접 기억을 지우라고 한 요청에서만 지운다" 를 돌려준다
- `MemoryService.accessOf(agentId)` 와 `McpCaptureJudge.originOf` 의 `externalRead` 를 넘겨 `MemoryForgetting.forget` 을 부르고 결과마다 글을 낸다. `FORGOTTEN` 은 "지웠다. 답 아래 지웠어요 줄의 되돌리기로 다음 메시지 전까지 되돌릴 수 있다", `GROUP` 은 "그룹 기억은 /memory 에서 관리자가 지운다", `NOT_READABLE` 은 내용을 말하지 않고 "/memory 에서 지운다", `SECRET_REFUSED` 는 `status=secret_refused.` 로 시작하는 비밀값 글(`McpMemoryRemember` 와 같은 글)
- `MemoryForgetRequests` port, `MemoryForgetRequester`, `MemoryForgetRunner` 를 지우고 `MemoryForgetting` 의 옛 메서드와 `MemoryForgetOutcome` 의 옛 값을 지운다
- `ControlPlaneActions` 의 머리 주석에 기억 지우기는 카드 없이 하지만 지난 줄이 카드로 보이게 정책을 남긴다고 적는다

### 2. 마이그레이션 `backend/src/main/resources/db/migration/V20261204150018__expire_pending_memory_forget.sql`

`UPDATE connector_action SET expires_at = created_at WHERE connector_id = 'fos-assistant' AND tool_name = 'memory_forget' AND status = 'PENDING';` 선례는 `V20261201234820__expire_pending_financial_limit_changes.sql` 이다. DDL 과 파일을 나눈다(rule-50).

### 3. `WithheldToolContent` 와 실행 사건

`remembers(toolName)` 가 `memory_forget` 도 참으로 본다(이름 끝 `memory_forget`). 시작과 끝 사건 모두 인자와 결과를 남기지 않는다.

### 4. 기억 기록 API

- `MemoryCaptureService.capturesOf` 가 지우기 기록은 줄이 없어도(확정 뒤) 낸다. `CapturedMemory.memory` 는 null 일 수 있다. `CapturedMemory` 에 `undoable` 을 더하고 지우기 기록은 `MemoryForgetting.undoable`, 그 밖은 참이다
- `ChatDtos.MemoryCaptureView` 에 `undoable` 을 더한다. 지우기 기록은 본문을 빈 글로, 줄이 없으면(확정 뒤) 제목도 빈 글로 내고 `status` 는 줄이 없거나 대기면 `FORGOTTEN` 이다. 대기 줄과 일부 지운 줄은 제목을 낸다(제목은 지운 값이 아니다)
- `DeployCheckCleaner.forgetCaptured` 가 `row.capture().memoryId()` 로 묶고, 지우기 기록이 있는 기억은 `MemoryForgetting.settle` 로 확정한 뒤 남은 줄이 있으면 지운다

### 5. 확정을 부르는 자리

- `ChatTurnRouting.saveQuestion` 의 새 질문 트랜잭션이 끝난 뒤 `MemoryForgetting.settleCaptured(user.id(), conversation.id())` 를 부른다. 예외는 경고 로그로 남기고 turn 을 막지 않는다
- 관리자 확정 `POST /api/v1/admin/memory/forget/settle`: `backend/src/main/java/com/bifos/assistant/admin/memory/presentation/MemoryForgetAdminController.java`(신규). `requireAdmin` 뒤 그 관리자 그룹 사용자 번호를 `AppUserRepository` 에서 읽어 `settleUsers` 를 부르고 `{ "settled": n }` 을 낸다. 확정한 수를 관리자 번호, 그룹 번호와 함께 로그로 남긴다

### 6. 이 phase 를 검증하는 테스트

- `backend/src/test/java/com/bifos/assistant/mcp/McpMemoryForgetToolTest.java`(다시 쓰기, HTTP 경계): "그 기억 지워 줘" 질문에서 카드 없이 지우고 결과에 내용이 없다, 질문에 지우라는 말이 없으면 거절, 맡긴 실행과 질문 없는 루트 거절, 그룹 기억 거절, 받지 않는 collection 거절, 남길 본문으로 일부 지우기, 남길 본문의 비밀값 거절, 먼저 살펴보기 거절, 스키마 밖 인자 오류, 승인 줄(`connector_action`)이 생기지 않는다
- `backend/src/test/java/com/bifos/assistant/hermes/infra/HermesRunEventStreamTest.java`: `memory_forget` 의 시작과 끝 사건에 인자와 결과가 없다
- `backend/src/test/java/com/bifos/assistant/chat/MemoryCaptureForgetApiTest.java`(신규): 지운 뒤 기록 API 가 `FORGOTTEN` 줄과 `undoable=true` 를 내고, 같은 대화에 사용자 메시지를 저장하면 `undoable=false` 이고 되돌리기가 409, 확정 뒤에도 "지웠어요" 줄이 남는다. 관리자 확정이 대기를 모두 확정하고 MEMBER 역할은 403
- 기존 테스트 고치기: `McpCallerInvariantTest`(인자 모양), `McpMemoryToolTest`(도구 목록), `McpToolCatalogTest`, `McpCaptureJudge` 를 쓰는 테스트는 그대로 통과해야 한다

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests 'com.bifos.assistant.mcp.McpMemoryForgetToolTest' --tests 'com.bifos.assistant.hermes.infra.HermesRunEventStreamTest' --tests 'com.bifos.assistant.chat.MemoryCaptureForgetApiTest' --tests 'com.bifos.assistant.mcp.McpCallerInvariantTest' --tests 'com.bifos.assistant.mcp.McpMemoryToolTest' --tests 'com.bifos.assistant.mcp.application.McpToolCatalogTest' --tests 'com.bifos.assistant.memory.MemoryForgettingTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpMemoryForgetTool.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/presentation/McpController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/port/MemoryForgetRequests.java` | 삭제 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/MemoryForgetRequester.java` | 삭제 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/MemoryForgetRunner.java` | 삭제 |
| `backend/src/main/java/com/bifos/assistant/connector/action/domain/ControlPlaneActions.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/application/MemoryForgetting.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/application/dto/MemoryForgetOutcome.java` | 수정 |
| `backend/src/main/resources/db/migration/V20261204150018__expire_pending_memory_forget.sql` | 신규 |
| `backend/src/main/java/com/bifos/assistant/runtime/domain/WithheldToolContent.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/application/MemoryCaptureService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/application/dto/CapturedMemory.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/presentation/ChatDtos.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/quality/application/DeployCheckCleaner.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/ChatTurnRouting.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/admin/memory/presentation/MemoryForgetAdminController.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/mcp/McpMemoryForgetToolTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/hermes/infra/HermesRunEventStreamTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/MemoryCaptureForgetApiTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/mcp/McpCallerInvariantTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/McpMemoryToolTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/application/McpToolCatalogTest.java` | 수정 |
