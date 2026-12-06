# Phase 05. 비슷한 주제 막기와 문서 갱신

**Execution profile**: standard

## 목표

새 문서를 만드는 호출 앞에서 같은 사용자의 비슷한 쓰는 중 주제 문서를 찾아 있으면 만들지 않고 번호를 돌려준다. 이 PR 의 동작을 기억 README 와 스키마 문서에 맞춘다.

**범위 외**: `replaces` 가 있는 지식 문서 합치기(PR2b).

## 컨텍스트

**요구사항**: REQ3

**근거 문서**: `docs/features/memory/memory-capture-rules/design.md` 의 "비슷한 주제 막기(PR2)", DECISION13, DECISION14

- 점수는 `MemoryRelevance.score`, 질의 벡터는 `QueryEmbedder.embed` 를 트랜잭션 밖에서 부른다(`McpToolService.searchMemory` 와 같다)
- 문맥 출처 줄은 `ExecutionContextSourceWriter.appendOnce` 로 남기고, 이미 보인 문서는 `ExecutionMemoryRefs` 가 읽는다(`usage` 는 출처 이름을 문자열로 다룬다)

## 작업 항목

### 1. `MemoryTopicSimilarity`(신규, `memory.application`)

후보는 요청자의 쓰는 중(보관 아님) 개인 맥락 주제 문서 가운데 그 실행이 받는 collection 의 것. 질의는 새 글의 주제와 요약(없으면 본문 앞 200자). 관련 있다고 나온 문서를 점수 순으로 낸다.

### 2. mcp 연결

`memory_remember` 의 새 줄(`memory_id`, `replaces` 없음)과 `knowledge_write` 의 새 key 앞에서 부른다. 비밀값과 인자 오류가 먼저다. 그 origin 실행의 `MEMORY_SIMILAR` 줄에 이미 있는 문서를 빼고, 남으면 상위 3개의 번호, 주제, collection 과 안내를 `status=similar_found` 로 돌려주고 그 문서들을 `MEMORY_SIMILAR`(`TITLE_ONLY`) 줄로 남긴다. 기록 상한에 세지 않는다. `ContextSource` 에 `MEMORY_SIMILAR` 를 더한다.

### 3. 품질 묶음

`memory-capture-rules.json` 에 스펙 REQ3 의 이사 마감 문항(같은 주제를 고쳐 쓴다)과 매운 음식 문항(같은 기억을 새로 만들지 않는다)을 더한다.

### 4. 문서

`docs/features/memory/memory/README.md`(요약 구역, 기억 화면 API, 지식 문서, 출처별 지우기, 비슷한 주제), `backend/docs/data-schema.md`(key, `MEMORY_SIMILAR`), 기능 README 의 PR 표, `docs/features/proactive/personal-knowledge/` 의 요약 구역 줄.

### 5. 계획서 지우기와 PR 본문

이 PR 에서 `docs/features/memory/memory-capture-rules/tasks/pr2a-topic-documents/` 를 지운다. PR 본문에 직전 이미지로 되돌리기 전에 할 일(지우기 대기 확정, `MEMORY_SIMILAR` 문맥 출처 줄 지우기)을 적는다.

### 6. 테스트

`MemoryTopicSimilarityTest`(신규, core 단위: 키워드만, 의미 점수 있음)와 `McpMemorySimilarTest`(신규, app 통합: 비슷한 문서가 있으면 만들지 않고 번호를 돌려준다, 같은 실행에서 같은 문서만 다시 걸리면 만든다, 다른 문서가 새로 걸리면 다시 돌려보낸다, `memory_id` 고치기와 `replaces` 가 있는 합치기는 검사하지 않는다, 지식 문서와 기억을 함께 본다).

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests 'com.bifos.assistant.memory.application.MemoryTopicSimilarityTest' :app:test --tests 'com.bifos.assistant.memory.McpMemorySimilarTest' --tests 'com.bifos.assistant.mcp.*'
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/memory/application/MemoryTopicSimilarity.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpMemoryRemember.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpKnowledgeTools.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/context/application/dto/ContextSource.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/usage/execution/application/ExecutionMemoryRefs.java` | 수정 |
| `backend/core/src/main/resources/quality/bundles/memory-capture-rules.json` | 수정 |
| `docs/features/memory/memory/README.md` | 수정 |
| `docs/features/memory/memory-capture-rules/README.md` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/memory/application/MemoryTopicSimilarityTest.java` | 신규 |
| `backend/app/src/test/java/com/bifos/assistant/memory/McpMemorySimilarTest.java` | 신규 |
