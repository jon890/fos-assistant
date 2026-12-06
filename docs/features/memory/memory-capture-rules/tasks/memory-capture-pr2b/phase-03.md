# Phase 03. 하루 정리 트리의 읽는 범위와 쓰기 규칙, 하루 상한

**Execution profile**: standard

## 목표

하루 정리 트리의 기억 도구와 조립이 그 실행의 `target_collection` 하나의 개인 기억만 다루고, 출처 없는 새 쓰기를 거절하며, 사용자마다 하루 10개 상한을 센다.

**범위 외**: 실행기와 코드 단계(phase 04).

## 컨텍스트

**요구사항**: REQ8

**근거 문서**: `docs/features/memory/memory-capture-rules/design.md` 의 "하루 정리(PR2)" 의 쓰기와 상한, "하루 정리 실행" 의 읽는 범위

- 기억 도구는 `memories.accessOf(origin.agentId())` 로 범위를 정한다(`McpToolService`, `McpMemoryRemember`, `McpKnowledgeTools`, `McpMemoryForgetTool`)
- 조립은 `ChatTurnRunner` 가 `contextAssembler.assemble(user, agentId, question)` 으로 한다. 살펴보기 turn 은 `CheckTurn` port 로 살펴보기만의 값을 넘긴다
- 한 답 상한은 `MemoryCaptureLimit.reached` 가 센다

## 의도 메모

- `MemoryAccess` 에 `personalOnly` 를 더해 그룹 기억을 빼고, `MemoryAccess.organize(collection)` 로 만든다. 조립(`MemoryService.injectableFor`), 검색(`MemoryRelevanceSearch`), 읽기(`readableByTool`)가 이 값을 본다
- 상한 방식은 mcp 가 트리 종류로 정해 요청 DTO 의 `OrganizeScope`(collection 과 오늘 하루 정리 트리의 실행 번호들)로 넘긴다. 상한을 세는 것은 memory 의 `MemoryCaptureLimit.organizeReached` 다
- 제안 줄(`PROPOSED`)은 이 트리에서만 `replaces` 로 받는다. 대기가 아니라 바로 지우고, 그 제안 기록의 `external_read` 와 제안을 만든 실행의 출처 표시를 넘겨받는다

## 작업 항목

### 1. 읽는 범위

- `MemoryAccess.organize(collection)`(`personalOnly` 참)와 그 판정을 조립, 검색, 읽기, `appendixOf` 에 반영한다
- `McpCaller` 에 하루 정리 collection(보통 실행은 null)을 두고 `McpCallerResolver` 가 `ProactiveCheckGuard.organizeCollectionOf` 로 채운다. 기억 도구 네 곳이 `caller` 의 값으로 접근 범위를 정한다. 하루 정리 트리면 `organize(target)` 이다. `mcp/application` 의 클래스 수가 상한(30)이라 새 클래스를 두지 않는다
- `CheckTurn` 에 `memoryCollection()`(기본 null)을 더하고 `ProactiveCheckRun` 이 하루 정리면 그 collection 을 낸다. `ChatTurnRunner` 가 값이 있으면 `contextAssembler.assembleOrganize(user, collection)` 을 쓴다

### 2. 쓰기 규칙과 상한

- `MemoryRememberRequest`, `KnowledgeWriteRequest`, `KnowledgeArchiveRequest` 에 `OrganizeScope organize`(보통 실행은 null)를 더한다
- 상한: 보통은 지금처럼 한 답 3. 하루 정리면 그날 그 사용자의 하루 정리 트리 실행이 남긴 기록 가운데 `ARCHIVED` 와 옛 주제 문서를 대신한 `CREATED`(`previous_status` 가 `PROPOSED` 가 아님)를 세어 10 이면 `DAILY_LIMIT` 이다
- 새로 만드는 쓰기는 `replaces` 가 없으면 `NO_SOURCE` 로 거절한다
- `replaces` 의 제안 줄 처리(`MemoryReplacements.consumeProposals`): 같은 사용자, 같은 collection 의 `PROPOSED` 줄을 지우고 그 출처 표시를 돌려준다. 제안만 대신한 쓰기의 기록은 `previous_status = PROPOSED` 다. 번호로 고치는 쓰기도 `replaces` 의 제안 줄을 받는다
- 하루 정리 트리에서는 `McpCaptureJudge.originOf` 의 표시(`UNATTENDED` 등)를 쓰지 않는다. 쓰거나 고친 문서에는 `CLEANUP` 과 옛 문서, 제안에서 이어받은 표시만 더한다. 사용자가 직접 말한 기억을 합친 문서가 출처별 지우기의 "사람이 묻지 않은 실행" 에 걸리지 않게 한다
- 하루 정리 트리의 번호로 고치는 쓰기는 `replaces` 에 고치기 제안 번호가 있을 때만 받는다. 출처 없는 고치기는 `NO_SOURCE` 다. 그래서 그날 바뀌는 것이 합치기와 보관 10개로 묶인다(스펙 REQ8 "하루에 바꾸는 것은 10개까지")
- 새 쓰기의 제목과 본문이 `replaces` 의 제안 줄과 같으면 그 제안을 받아들이는 분기(`existingOutcome`)로 가고, 받아들인 줄은 지울 제안에서 뺀다. 지울 제안 줄은 받아들이기 판단 뒤에 지운다
- 쓰거나 고친 문서에 `CLEANUP` 표시를 더한다. 제안의 표시는 mcp 가 `McpCaptureJudge` 로 계산한다(`external_read` 면 `EXTERNAL`, 제안을 만든 실행이 사람 turn 의 루트가 아니면 `UNATTENDED`)
- 결과 글: `NO_SOURCE` 는 "정리에서는 새 기억을 만들지 않는다", `DAILY_LIMIT` 은 "오늘 정리의 상한에 닿았다"

### 3. 이 phase 를 검증하는 `backend/app/src/test/java/com/bifos/assistant/mcp/McpMemoryOrganizeWriteTest.java`

- 하루 정리 트리에서 다른 collection 과 그룹 기억을 `memory_search`, `memory_read` 로 읽지 못함
- 조립의 Memory 구역에 그 collection 의 개인 기억만 있음
- `replaces` 없는 새 쓰기 거절, 제안 번호를 준 새 쓰기는 제안을 지우고 표시를 이어받음, 고치기 제안 처리
- 합치기와 보관 10개 뒤 11번째는 상한 문구, 제안만 처리한 쓰기는 상한에 세지 않음
- 보통 실행의 한 답 상한 3 은 그대로
- 하루 정리로 합친 문서에 `UNATTENDED` 가 새로 붙지 않음, 출처 없는 고치기 거절, 제안과 글이 같은 새 쓰기가 받아들이는 분기로 가고 그 줄이 남음

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :app:test --tests '*McpMemoryOrganizeWriteTest' --tests '*McpKnowledgeToolTest' --tests '*McpMemorySimilarTest' --tests '*MemorySearchTest' --tests '*MemoryCaptureConcurrencyTest'
cd backend && orch slot heavy -- ./gradlew checkstyleMain checkstyleTest
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/memory/application/dto/MemoryAccess.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/dto/OrganizeScope.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/dto/MemoryRememberRequest.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/dto/MemoryRememberOutcome.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/MemoryService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/MemoryRelevanceSearch.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/MemoryCaptureLimit.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/MemoryCaptureService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/MemoryReplacements.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/KnowledgeDocuments.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/infra/MemoryCaptureRepository.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/context/application/ContextAssembler.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/port/CheckTurn.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/ChatTurnRunner.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/dto/McpCaller.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpCallerResolver.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpMemoryRemember.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpKnowledgeTools.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpToolService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpMemoryForgetTool.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/mcp/McpMemoryOrganizeWriteTest.java` | 신규 |
