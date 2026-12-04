# Phase 01. 바로 저장과 출처 표시 저장, 먼저 살펴보기의 쓰기 막기

**Execution profile**: standard

## 목표

`memory_remember`, `knowledge_write`, `knowledge_archive` 가 출처와 상관없이 바로 저장하고, 지금 바로 저장을 막던 출처 조건은 `memory.provenance` 의 표시로 남긴다. 먼저 살펴보기와 처음 채우기 트리는 기억을 쓰지 않는다.

**범위 외**: 비밀값 막기(phase 2), 지시와 도구 설명의 기준 문구(phase 3), 목록 API 와 화면의 표시(PR1b), 지우기(PR1b).

## 컨텍스트

**요구사항**: REQ2, REQ5

**근거 문서**: `docs/features/memory/memory-capture-rules/spec.md`, `docs/features/memory/memory-capture-rules/design.md` 의 "저장 판정을 출처 표시로 바꾼다", "남아 있는 제안과 거절 줄", "출처 표시", `docs/adr/ADR-20261204-memory-auto-save.md`

- 지금 판정: `backend/src/main/java/com/bifos/assistant/mcp/application/McpCaptureJudge.java` 의 `directAllowed`, `directKnowledgeAllowed`, `externalRead`. 저장 서비스는 `memory/application/MemoryCaptureService.java`, `memory/application/KnowledgeDocuments.java`
- JSON 컬럼은 `proactive/check/domain/ProactiveCheck.java` 의 `report_json` 처럼 `@Convert` 와 `@JdbcTypeCode(SqlTypes.JSON)` 을 함께 쓴다. H2 가 글을 JSON 문자열로 감싸지 않게 한다
- 운영 Java 파일 상한은 500줄이다. `Memory.java`(492줄)는 칸 하나와 Lombok `@Setter` 만 더하고 더하는 규칙은 값 객체 `MemoryProvenance` 에 둔다. `MemoryService.java`(500줄)는 줄을 늘리지 않고 화면 고치기를 `MemoryRevisionWriter.reviseOnScreen` 으로 보낸다

## 의도 메모

- `direct` 칸을 남겨 늘 참으로 넘기는 대신 판정 자체를 지운다. 거짓이 올 길이 없는 칸은 읽는 사람을 속인다
- 부정 표지(`MemoryNegation`)와 민감 판정(`MemorySensitiveHints`)은 다른 호출자가 없어 파일째 지운다. 작업 지식 PR4b 가 필요하면 그쪽에 새로 둔다
- 거절 줄을 지우고 같은 중복 키로 새로 넣을 때는 지운 뒤 `flush` 한다. Hibernate 는 한 flush 에서 INSERT 를 DELETE 보다 먼저 보낸다
- 지식 문서의 거절 제안은 key 를 비우므로 같은 key 로 걸리지 않는다. 같은 key 의 남은 제안만 받아들인다
- origin 실행 자신은 질문 없는 실행에서 뺀다. 결과 전달 turn 의 기억은 `UNATTENDED` 하나만 받는다
- 처음 채우기 실행기는 `@Scheduled` 를 지워 예약을 끈다. 설정 값으로 끄면 환경 변수가 다시 켤 수 있다. 실행기와 테이블은 테이블 지우기 순서 ADR 대로 뒤 PR 이 지운다
- 에이전트는 제안을 만들지 않지만 남은 제안은 사람이 화면에서 받아들인다(스펙 DECISION42). 받아들이기 테스트는 남은 제안을 직접 만든다

## 작업 항목

### 1. 마이그레이션과 표시 값

- `V20261204114459__memory_provenance.sql`: `memory.provenance` JSON NULL(DDL 만, rule-50)
- `MemoryProvenance`(종류 `EXTERNAL`, `UNATTENDED`, `CLEANUP`, 표시 `Mark`, 더하기 `with`: 종류와 대화가 같으면 늦은 것 하나, 종류마다 최근 대화 5개), `MemoryProvenanceConverter`, `Memory.provenance`

### 2. 판정 `McpCaptureJudge.provenanceOf`

- `UNATTENDED`: origin 이 루트가 아니거나 대화가 없거나 사람의 질문이 없다
- `EXTERNAL`: `externalRead` 거나 질문 없는 루트 실행(origin 자신, 아침 브리핑, 예약 turn 제외)이 같은 시작 시각 뒤에 있다. `ExecutionQuestionRepository.findRunIdsWithoutQuestion` 이 `since`(`started_at`)를 받는다

### 3. 도구와 저장

- 도구 정의에서 `sensitive`, `evidence`, `propose_only` 를 빼고 인자로 오면 받고 버린다
- 요청 DTO 의 `direct`, `sensitive`, `captureLimit` 을 지우고 `provenance` 를 더한다. 제안 결과값(`PROPOSED` 등)과 결과 글을 지운다
- `MemoryCaptureService`: 늘 바로 저장. 같은 글의 제안은 요약이 달라도 받아들이고 이번 요약과 표시를 둔다. 같은 글의 거절 줄은 지우고 새로 만든다. 합치기는 옛 기억의 표시를 이어받는다
- `KnowledgeDocuments`: 늘 바로 쓰고 보관한다. 같은 key 의 남은 제안은 이번 본문으로 받아들인다
- `MemoryService.update`, `reviseDocument`: 본문이 바뀌면 표시를 비운다(`MemoryRevisionWriter.reviseOnScreen`)

### 4. 먼저 살펴보기와 처음 채우기

- `McpController.CHECK_TREE_TOOLS` 에서 `knowledge_write`, `knowledge_archive`, `memory_forget` 을 빼고, 살펴보기 트리의 기억 쓰기 도구는 "먼저 살펴보기는 기억을 쓰지 않는다." 로 거절한다(`McpToolService.memoryWriteInCheck`)
- `KnowledgeSeedRunner` 의 예약과 `assistant.knowledge-seed.run-cron` 을 지운다

### 5. 테스트

- `McpMemoryRememberToolTest`: 바깥 도구, 커넥터 읽기, 중계, 하위 에이전트, 앞 실행, 질문 없는 루트 실행, 답장으로 집은 옮긴 줄, 메일을 읽은 브리핑, 바깥 도구를 쓴 예약 turn, 파일을 읽은 기억 이전은 바로 저장하고 `EXTERNAL`. 질문이 없거나 남의 질문이면 `UNATTENDED`. 부정이 어긋난 글과 민감한 글도 바로 저장. 어제 session 의 결과 전달 turn 은 오늘 표시를 붙이지 않음. 남은 제안 받아들이기와 거절 줄 바꾸기. 옛 인자를 받아도 바로 저장
- `McpKnowledgeToolTest`: 바깥 도구 뒤 쓰기, 고치기, 보관이 바로 되고 고치기에 표시. 살펴보기와 처음 채우기 트리에서 세 도구 거절
- `McpMemoryReplacesToolTest`: 합친 새 기억이 옛 표시를 이어받음. 남은 합치기 제안 받아들이기
- `KnowledgeDocumentsTest`: 바깥 글 쓰기의 표시, 대화 고치기는 유지, 화면 고치기는 비움, 같은 key 의 남은 제안 받아들이기
- `MemoryServiceTest`: 화면 본문 고치기는 표시를 비우고 항상 넣기만 바꾸면 남김
- `MemoryProvenanceTest`: 더하기 규칙과 JSON 왕복
- `McpMemoryForgetToolTest`, `WakeWriteBoundaryContractTest`: 살펴보기의 거절 문구
- `KnowledgeSeedRunnerTest`, `MemoryEncryptionTest`, `MemoryCaptureConcurrencyTest`: 새 요청 모양
- `test/e2e/scenarios/memory-remember-mcp.ts`: 부정이 어긋난 글과 바깥 도구 뒤 호출도 바로 저장

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests '*McpMemoryRememberToolTest' --tests '*KnowledgeDocumentsTest' --tests '*McpKnowledgeToolTest' --tests '*McpMemoryReplacesToolTest' --tests '*McpMemoryForgetToolTest' --tests '*WakeWriteBoundaryContractTest' --tests '*KnowledgeSeedRunnerTest' --tests '*MemoryEncryptionTest' --tests '*MemoryServiceTest' --tests '*MemoryCaptureConcurrencyTest' --tests '*MemoryProvenanceTest' --tests '*McpToolCatalogTest'
cd backend && ./gradlew checkstyleMain checkstyleTest spotlessCheck
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/resources/db/migration/V20261204114459__memory_provenance.sql` | 신규 |
| `backend/src/main/java/com/bifos/assistant/memory/domain/MemoryProvenance.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/memory/domain/MemoryProvenanceConverter.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/memory/domain/entity/Memory.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/domain/MemoryNegation.java` | 삭제 |
| `backend/src/main/java/com/bifos/assistant/memory/application/MemorySensitiveHints.java` | 삭제 |
| `backend/src/main/java/com/bifos/assistant/memory/application/MemoryCaptureService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/application/KnowledgeDocuments.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/application/MemoryRevisionWriter.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/application/MemoryService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/application/dto/MemoryRememberRequest.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/application/dto/KnowledgeWriteRequest.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/application/dto/KnowledgeArchiveRequest.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/application/dto/MemoryRememberOutcome.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/application/dto/KnowledgeResult.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpCaptureJudge.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpMemoryRemember.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpKnowledgeTools.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpToolService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/presentation/McpController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/presentation/McpDtos.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/presentation/McpKnowledgeCalls.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/infra/ExecutionQuestionRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/application/ExecutionQuestions.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/TurnQuestions.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/seed/application/KnowledgeSeedRunner.java` | 수정 |
| `backend/src/main/resources/application.yml` | 수정 |
| `backend/src/test/resources/application-test.yml` | 수정 |
| `backend/src/test/java/com/bifos/assistant/memory/domain/MemoryProvenanceTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/mcp/McpMemoryRememberToolTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/McpKnowledgeToolTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/McpMemoryReplacesToolTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/McpMemoryForgetToolTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/application/McpToolCatalogTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/application/NegationMarkersTest.java` | 삭제 |
| `backend/src/test/java/com/bifos/assistant/memory/application/MemorySensitiveHintsTest.java` | 삭제 |
| `backend/src/test/java/com/bifos/assistant/memory/KnowledgeDocumentsTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/memory/MemoryServiceTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/memory/MemoryEncryptionTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/memory/MemoryCaptureConcurrencyTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/proactive/KnowledgeSeedRunnerTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/proactive/WakeWriteBoundaryContractTest.java` | 수정 |
| `test/e2e/scenarios/memory-remember-mcp.ts` | 수정 |
