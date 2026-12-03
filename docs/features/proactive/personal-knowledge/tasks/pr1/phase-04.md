# Phase 04. 모델 도구 knowledge_write, knowledge_archive 와 memory_read 링크 풀이

**Execution profile**: standard

## 목표

Control Plane MCP 에 두 도구를 더하고, 기억 지침에 개인 지식 단락을 넣고, `memory_read` 가 지식 문서의 `[[key]]` 를 번호로 풀어 덧붙이게 한다.

**범위 외**: 살펴보기 입력의 개인 지식 절과 반응(PR2), 처음 채우기(다 PR).

## 컨텍스트

**요구사항**: REQ2, REQ3, REQ6

**근거 문서**: `docs/features/proactive/personal-knowledge/design.md` 의 "모델이 지식 문서를 쓰는 길", "`memory_read` 의 링크 풀이", `docs/features/memory/memory/README.md` 의 "바로 저장 판정"

- 도구 등록은 `McpToolCatalog`(정의), `McpController`(이름과 처리, 살펴보기 트리 판정)를 따른다. 인자 검사는 `McpTaskCalls` 처럼 presentation 의 `McpKnowledgeCalls` 가 한다.
- fos-ctx 의 `REQUIRED_TOOLS` 에는 넣지 않는다. 서버가 서명 없는 호출을 거절한다(`memory_forget` 과 같다).
- 사건 실행과 브리핑 트리에서는 fos-ctx 의 `tool_guard` 가 안전 목록 밖의 모든 도구를 `EventToolGuard` 에 묻고, 그 판정이 사건과 브리핑 트리면 도구 이름과 상관없이 막는다. 그래서 두 도구도 그 트리에서 막히고 이 PR 은 그 판정을 고치지 않는다. 그 트리의 지식 제안은 PR2 가 다룬다.

## 의도 메모

- 두 도구는 collection 과 범위를 인자로 받지 않는다. 그래서 모델이 지식 밖 문서나 그룹 지식을 쓰는 길이 없다. 도구 목록 전체 테스트로 지킨다.
- 살펴보기 트리에서는 받지 않는다. 그 트리의 제안은 답 아래 카드로 보이지 않고 검토 목록은 나 PR 이 만든다(verify 지적). 트리에서 받는 것은 나 PR 뒤로 미룬다.
- `INTERNAL_TOOLS` 에 두 도구를 더한다. 결과 글에 바깥 글이 없다.

## 작업 항목

### 1. `mcp/application/McpKnowledgeTools.java` 신규

정의 두 개와 처리. `document_key` 는 `[a-z0-9][a-z0-9-]{0,127}`, 제목 200자, 본문 12000자(문서 API 와 같다). 판정은 `McpCaptureJudge`, 저장은 `KnowledgeDocuments`. 결과 글은 결과마다 한 줄이다.

### 2. `mcp/presentation/McpKnowledgeCalls.java` 신규, `McpController`, `McpToolCatalog` 수정

### 3. `WithheldToolContent` 의 지식 도구, `HermesRunEventStream` 이 그 판정을 쓴다

### 4. `MemoryInstructions` 에 개인 지식 단락

`# 개인 지식` 절을 `# 기억` 뒤에 둔다. 가짜 Hermes 가 지침 절을 제목으로 빼므로 `MODEL_GUIDE_HEADERS` 에 그 제목을 더한다. phase 01 의 이동이 깬 `fake-hermes-controls.test.ts` 의 상수 자리도 여기서 고친다.

### 5. `KnowledgeDocuments.appendixOf`, `McpToolService.readMemory` 가 덧붙인다

application 직하 클래스 수 상한(25) 때문에 링크 풀이는 `KnowledgeDocuments` 에 두고, `mcp` 의 `NegationMarkers` 감싸개는 지우고 `McpCaptureJudge` 가 `MemoryNegation` 을 바로 쓴다.

"가리키는 문서" 줄. key 는 20개까지, 그 에이전트가 읽을 수 있는 문서는 `- [[key]] 번호 N: 제목`, 없으면 `- [[key]] 없음`.

### 6. 테스트 `backend/src/test/java/com/bifos/assistant/mcp/McpKnowledgeToolTest.java`

- 바깥 글을 읽지 않은 사람 turn 에서 `knowledge_write` 가 바로 만들고 `CREATED` 기록이 생긴다. 바깥 도구를 부른 대화와 `propose_only` 에서는 제안이다. 살펴보기 트리에서는 도구를 받지 않는다.
- `tools/list` 의 모든 도구 가운데 `collection` 인자로 문서를 쓰는 도구가 없고, `memory_remember` 가 `knowledge` 를 거절한다.
- `knowledge_archive` 바로 보관과 보관 제안.
- `memory_read` 가 링크를 풀고, 다른 사용자의 같은 key 는 풀지 않는다.
- 실행 사건에 도구 인자가 남지 않는다(`HermesRunEventStream` 판정 단위 테스트).
- 형식이 틀린 `document_key`, 상한을 넘는 제목과 본문은 인자 오류다. 도구 인자에 `collection` 이나 범위가 있으면 인자 오류이고, 만든 문서는 늘 `USER` 범위의 `knowledge` 다.
- 보관한 문서를 `memory_read` 로 읽으면 읽을 수 없다는 응답이다.

## 검증

```bash
node --test test/e2e/unit/fake-hermes-controls.test.ts
cd backend && ./gradlew test --tests '*McpKnowledgeToolTest' --tests '*McpToolCatalogTest' --tests '*McpToolServiceTest' --tests '*McpMemoryRememberToolTest' --tests '*McpMemoryToolTest' --tests '*HermesRunEventStream*' --tests '*WithheldToolContent*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpKnowledgeTools.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/mcp/presentation/McpKnowledgeCalls.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/mcp/presentation/McpController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpToolCatalog.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpCaptureJudge.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpToolService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/application/KnowledgeDocuments.java` | 수정 (링크 풀이) |
| `backend/src/main/java/com/bifos/assistant/mcp/application/NegationMarkers.java` | 삭제 |
| `backend/src/test/java/com/bifos/assistant/mcp/application/NegationMarkersTest.java` | 수정 (MemoryNegation 을 본다) |
| `backend/src/main/java/com/bifos/assistant/runtime/domain/WithheldToolContent.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/hermes/infra/HermesRunEventStream.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/context/application/MemoryInstructions.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/McpKnowledgeToolTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/mcp/application/McpToolCatalogTest.java` | 수정 (생성자와 도구 목록) |
| `backend/src/test/java/com/bifos/assistant/mcp/application/McpToolServiceTest.java` | 수정 (생성자) |
| `backend/src/test/java/com/bifos/assistant/chat/ArtifactMcpValidationTest.java` | 수정 (생성자) |
| `backend/src/test/java/com/bifos/assistant/mcp/McpContentDraftSnapshotsTest.java` | 수정 (생성자) |
| `backend/src/test/java/com/bifos/assistant/mcp/McpMemoryToolTest.java` | 수정 (도구 목록) |
| `test/e2e/fake-hermes/scenario-fixtures.ts` | 수정 (가짜 Hermes 가 빼는 지침 제목에 `# 개인 지식`) |
| `test/e2e/unit/fake-hermes-controls.test.ts` | 수정 (기억 지침 상수의 자리) |
