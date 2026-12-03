# Phase 01. 500줄 상한 근처 파일에서 뒤 phase 가 고칠 코드를 옮긴다

**Execution profile**: standard

## 목표

뒤 phase 가 코드를 더할 파일이 파일 길이 상한(500줄)에 걸리지 않게, 동작을 바꾸지 않고 코드만 옮긴다. 코디네이터가 이동만 하는 커밋으로 나누라고 했다.

**범위 외**: 새 동작. 이 phase 의 커밋은 이동과 그에 따른 참조 고침만 담는다.

## 컨텍스트

**요구사항**: 없음(뒤 phase 의 준비)

**근거 문서**: `docs/features/proactive/personal-knowledge/design.md` 의 "모델이 지식 문서를 쓰는 길", `docs/code-rules/rule-44.md`

지금 길이: `Memory.java` 499, `McpToolService.java` 500, `McpController.java` 494, `ContextAssembler.java` 494, `MemoryCaptureService.java` 494.

## 의도 메모

- 바로 저장 판정 조건 1~5 를 따로 두면 `knowledge_write`, `knowledge_archive` 가 `memory_remember` 와 같은 판정을 쓴다(설계 "바로 저장 판정은 ... 판정기 하나로").
- `Memory.proposedUser` 는 `Memory.proposed` 에 core collection 과 `SEARCH` 를 준 것과 같다. 몸통을 위임으로 바꿔 줄을 비운다.

## 작업 항목

### 1. `mcp/application/McpCaptureJudge.java` 신규

`McpMemoryRemember` 의 `INTERNAL_TOOLS`, `directAllowed`, `hasUnaskedRun`, `externalRead` 를 옮긴다. 공개 메서드는 `externalRead(Long conversationId)` 와 `directAllowed(McpCaller, AgentExecution, String content, String summary)` 다. `McpMemoryRemember` 와 `McpFollowUpTools` 는 이 클래스를 부른다. 테스트의 `McpMemoryRemember.INTERNAL_TOOLS` 참조를 옮긴다.

### 2. `McpToolService.remember` 위임 제거

컨트롤러가 `McpMemoryRemember.remember` 를 바로 부른다(`remember` 를 public 으로). `McpToolService` 의 필드와 메서드를 지운다.

### 3. `context/application/MemoryInstructions.java` 신규

`ContextAssembler.MEMORY_INSTRUCTIONS` 글을 `MemoryInstructions.SECTION` 으로 옮긴다.

### 4. `Memory.proposedUser` 를 `proposed` 위임으로

## 검증

```bash
cd backend && ./gradlew compileJava compileTestJava
cd backend && ./gradlew test --tests '*McpMemoryRememberToolTest' --tests '*McpFollowUpDirectToolTest' --tests '*ContextAssemblerTest' --tests '*MemoryServiceTest'
```

**테스트 예외**: 동작이 같아 새 테스트가 없다. 위 기존 테스트가 이동 뒤 동작을 지킨다.

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpCaptureJudge.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpMemoryRemember.java` | 수정 (판정을 옮김) |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpFollowUpTools.java` | 수정 (참조) |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpToolService.java` | 수정 (위임 제거) |
| `backend/src/main/java/com/bifos/assistant/mcp/presentation/McpController.java` | 수정 (참조) |
| `backend/src/main/java/com/bifos/assistant/context/application/MemoryInstructions.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/context/application/ContextAssembler.java` | 수정 (글을 옮김) |
| `backend/src/main/java/com/bifos/assistant/memory/domain/entity/Memory.java` | 수정 (위임) |
| `backend/src/test/java/com/bifos/assistant/mcp/McpFollowUpDirectToolTest.java` | 수정 (참조) |
| `backend/src/test/java/com/bifos/assistant/chat/ArtifactMcpValidationTest.java` | 수정 (생성자) |
| `backend/src/test/java/com/bifos/assistant/mcp/McpContentDraftSnapshotsTest.java` | 수정 (생성자) |
| `backend/src/test/java/com/bifos/assistant/mcp/application/McpToolCatalogTest.java` | 수정 (생성자) |
| `backend/src/test/java/com/bifos/assistant/mcp/application/McpToolServiceTest.java` | 수정 (생성자) |
