# Phase 01. 바로 저장과 출처 표시 저장

**Execution profile**: standard

## 목표

`memory_remember`, `knowledge_write`, `knowledge_archive` 가 출처와 상관없이 바로 저장하고, 지금 바로 저장을 막던 출처 조건은 `memory.provenance` 의 표시로 남긴다.

**범위 외**: 비밀값 막기(phase 2), 먼저 살펴보기의 쓰기 막기(phase 3), 목록 API 와 화면의 표시(phase 5), 지우기(PR1b).

## 컨텍스트

**요구사항**: REQ2, REQ5

**근거 문서**: `docs/features/memory/memory-capture-rules/spec.md`, `docs/features/memory/memory-capture-rules/design.md` 의 "저장 판정을 출처 표시로 바꾼다", "남아 있는 제안과 거절 줄", "출처 표시", `docs/adr/ADR-20261204-memory-auto-save.md`

- 지금 판정: `backend/src/main/java/com/bifos/assistant/mcp/application/McpCaptureJudge.java` 의 `directAllowed`, `directKnowledgeAllowed`, `externalRead`. 저장 서비스는 `memory/application/MemoryCaptureService.java`, `memory/application/KnowledgeDocuments.java`
- JSON 컬럼 변환은 `memory/domain/ReplacedMemoryIdsConverter.java` 모양을 따른다
- `Memory.java` 는 492줄이고 운영 Java 파일 상한은 500줄이다. 표시 값과 합치기 규칙은 새 값 객체에 두고 엔티티에는 칸과 메서드 두세 개만 더한다

## 의도 메모

- `direct` 칸을 남겨 늘 참으로 넘기는 대신 판정 자체를 지운다. 거짓이 올 길이 없는 칸은 읽는 사람을 속인다
- 출처 표시의 대화 링크는 phase 5 가 푼다. 이 phase 는 대화 번호와 실행 번호만 저장한다
- 부정 표지(`MemoryNegation`)와 민감 판정(`MemorySensitiveHints`)은 다른 호출자가 없으면 파일째 지운다. 작업 지식 PR4b 가 필요하면 그쪽에 새로 둔다(설계 "다른 기능과의 의존")

## 작업 항목

### 1. 마이그레이션 `backend/src/main/resources/db/migration/V20261204114459__memory_provenance.sql`

`ALTER TABLE memory ADD COLUMN provenance JSON NULL;` DDL 만 둔다(rule-50). 예약한 번호다.

### 2. 표시 값 `memory/domain/MemoryProvenance.java` 와 변환기

- `record MemoryProvenance(List<Mark> marks)`, `record Mark(Kind kind, Long conversationId, Long executionId, Instant at)`, `enum Kind { EXTERNAL, UNATTENDED, CLEANUP }`. JSON 은 `{"version":1,"marks":[...]}`
- `MemoryProvenance with(List<Mark> added)`: 같은 종류와 대화의 표시는 하나(최근 시각), 종류마다 최근 대화 5개까지
- `MemoryProvenanceConverter`(`@Converter`): 빈 표시는 `NULL`, 모양이 어긋나면 실패
- `Memory` 에 `provenance` 칸(`@Convert`), `provenance()`, `markProvenance(List<Mark>)`, `clearProvenance()`

### 3. 판정 `mcp/application/McpCaptureJudge.java`

- `directAllowed`, `directKnowledgeAllowed` 를 지우고 `List<Mark> provenanceOf(McpCaller caller, AgentExecution origin)` 로 바꾼다
- `UNATTENDED`: origin 이 루트가 아니거나(부모 있음), 대화가 없거나, 사람의 질문(`TurnQuestions.questionOf`)이 없다
- `EXTERNAL`: `externalRead(conversationId)` 거나 질문 없는 루트 실행(아침 브리핑, 예약 turn 제외)이 있다. 질문 없는 실행 질의는 `externalReadSince` 와 같은 시작 시각부터 본다. `ExecutionQuestionRepository` 에 시각을 받는 질의를 더하고 `ExecutionQuestions`, `TurnQuestions` 가 넘긴다
- `externalRead` 는 기록(`memory_capture.external_read`)에 계속 쓴다

### 4. 도구 `mcp/application/McpMemoryRemember.java`, `McpKnowledgeTools.java`, `mcp/presentation/McpController.java`, `McpDtos.java`, `McpKnowledgeCalls.java`

- 도구 정의에서 `sensitive`, `evidence`, `propose_only` 를 뺀다. 인자 허용 목록에는 남겨 받으면 무시한다(옛 스킬이 인자 오류를 받지 않게)
- 요청 DTO(`MemoryRememberRequest`, `KnowledgeWriteRequest`, `KnowledgeArchiveRequest`)의 `direct`, `sensitive` 칸을 지우고 `List<Mark> provenance` 를 더한다
- 결과 글에서 `PROPOSED`, `UPDATE_PROPOSED`, `ALREADY_PROPOSED`, `REJECTED_BEFORE`, `ARCHIVE_PROPOSED` 를 지운다(결과 enum 에서도). 도구 설명의 제안 문구는 phase 4 가 다시 쓴다

### 5. 저장 `memory/application/MemoryCaptureService.java`, `KnowledgeDocuments.java`

- 늘 바로 저장한다. `proposeUpdate`, 제안 만들기, 민감 판정을 지운다
- 같은 글의 제안(`PROPOSED`)은 요약이 달라도 받아들이고 이번 호출의 요약과 표시를 둔다. 같은 글의 거절 줄(`REJECTED`)은 지우고 새로 만든다
- 같은 key 의 지식 문서 제안은 이번 본문으로 고쳐 받아들인다. 거절한 같은 key 줄은 지우고 새로 만든다
- 새로 만들기, 고치기, 보관, 제안 받아들이기, 합치기 모두 이번 호출의 표시를 `markProvenance` 로 더한다. 합치기(`MemoryReplacements.supersede`)는 옛 줄의 표시도 새 줄로 옮긴다
- `knowledge_archive` 는 표시를 더하지 않는다(본문이 바뀌지 않는다)

### 6. 화면의 고치기 `memory/application/MemoryService.java`

- `update(user, id, content, alwaysInject, archivable)` 와 `reviseDocument` 가 본문을 바꿀 때 `clearProvenance()` 한다. 꺼내는 방식만 바꾸거나 보관, 되살리기면 두다

### 7. 테스트

- `McpMemoryRememberToolTest` 의 출처 판정: 사람 turn 은 표시 없음, 바깥 도구 뒤 `EXTERNAL`, 맡긴 실행과 예약 turn 은 `UNATTENDED`, 결과 전달 turn 이 있던 기본 대화에서 사람의 말은 `UNATTENDED` 가 아니고 `EXTERNAL`, 어제 session 의 결과 전달 turn 은 오늘 표시를 붙이지 않음
- 기억 도구 통합 테스트: 바깥 도구를 쓴 대화, 맡긴 실행, 부정이 어긋난 글, 민감 낱말이 든 글에서 `CREATED` 가 남는다. 같은 글의 제안은 요약이 달라도 받아들인다. 거절 줄은 지우고 새로 만든다
- `MemoryProvenanceTest`: 합치기, 종류마다 5개 상한, 변환기 왕복
- `MemoryServiceTest`: 본문 고치기는 표시를 비우고 항상 넣기만 바꾸면 남는다

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests '*McpCaptureJudge*' --tests '*MemoryCapture*' --tests '*KnowledgeDocument*' --tests '*MemoryProvenance*' --tests '*MemoryService*' --tests '*McpMemory*' --tests '*McpKnowledge*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/resources/db/migration/V20261204114459__memory_provenance.sql` | 신규 |
| `backend/src/main/java/com/bifos/assistant/memory/domain/MemoryProvenance.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/memory/domain/MemoryProvenanceConverter.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/memory/domain/entity/Memory.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpCaptureJudge.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpMemoryRemember.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpKnowledgeTools.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/presentation/McpController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/presentation/McpDtos.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/presentation/McpKnowledgeCalls.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/application/MemoryCaptureService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/application/KnowledgeDocuments.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/application/MemoryReplacements.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/application/MemoryService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/application/dto/MemoryRememberRequest.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/application/dto/KnowledgeWriteRequest.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/application/dto/KnowledgeArchiveRequest.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/application/dto/MemoryRememberOutcome.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/application/dto/KnowledgeResult.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/application/MemorySensitiveHints.java` | 삭제 |
| `backend/src/main/java/com/bifos/assistant/memory/domain/MemoryNegation.java` | 삭제 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/infra/ExecutionQuestionRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/application/ExecutionQuestions.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/TurnQuestions.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/memory/domain/MemoryProvenanceTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/mcp/McpMemoryRememberToolTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/McpKnowledgeToolTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/memory/KnowledgeDocumentsTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/memory/MemoryServiceTest.java` | 수정 |
