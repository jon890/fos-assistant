# Phase 02. knowledge collection 을 모든 에이전트가 받고 사용자 범위로만 둔다

**Execution profile**: standard

## 목표

그룹의 collection 목록에 `knowledge` 를 늘 붙이고, 찾은 모든 에이전트가 그것을 받게 한다. 지식 문서는 `USER` 범위의 받아들인 문서만 목록과 실행에 든다.

**범위 외**: 관리자 화면의 끌 수 없는 줄 표시(나 PR).

## 컨텍스트

**요구사항**: REQ1(서버의 사용자별 격리), REQ4, REQ5

**근거 문서**: `docs/features/proactive/personal-knowledge/design.md` 의 "`knowledge` collection", `docs/adr/ADR-20261203-personal-knowledge.md`

- 의존 방향은 `memory → agent` 다. key 상수는 `agent` 의 `AgentMemoryGrants.KNOWLEDGE` 에 두고 `MemoryCollection.KNOWLEDGE` 가 그것을 쓴다.
- 조립(`ContextAssembler`), `memory_read`, `memory_search` 는 `MemoryService.accessOf` 의 허용을 읽으므로 고치지 않는다.
- 지금 문서 API 는 늘 `USER` 범위로 만든다(`Memory.document`). 그룹 범위가 생기는 길은 사람의 Memory 생성(`MemoryService.create`)뿐이다.

## 의도 메모

- `MemoryService.create` 는 `knowledge` collection 을 범위와 상관없이 거절한다. 그룹 범위 지식(REQ5)과 `knowledge` 의 일반 기억 항목(설계 "`knowledge` collection 에 `MEMORY` 줄이 생기지 않게") 을 한 번에 막는다.
- 문서 목록과 하나 읽기는 받아들였고 대체되지 않은 문서만 낸다. 이제 문서 제안과 대체된 문서가 생기기 때문이다(설계 "보관").

## 작업 항목

### 1. collection 목록과 허용

- `AgentMemoryGrants.KNOWLEDGE = "knowledge"`. `AgentMemoryCollectionService.grantsOf` 가 에이전트를 찾았으면 더한다. `replace` 는 `next` 와 지금 줄에서 `knowledge` 를 빼고 판정한다.
- `MemoryCollection.KNOWLEDGE`(이름 "개인 지식"). `MemoryCollectionService.collectionsOf` 가 목록 끝에 없으면 붙인다.

### 2. 거절

- `MemoryService.create` 가 `knowledge` 면 `VALIDATION_FAILED`.
- `McpMemoryRemember.remember` 가 `collection = knowledge` 면 "지식은 knowledge_write 로 남긴다" 결과 글로 거절한다.
- `MemoryService.requireOwnDocument` 가 `ACCEPTED` 이고 대체되지 않은 문서만 받고, `documentsOf` 도 같은 조건으로 고른다.
- `MemoryService.proposalsOf` 는 `MEMORY` 항목만 낸다. 가만 배포된 동안 지식 문서 제안이 지금 화면의 판정 카드에 올라 `/memory` 에서 찾지 못하는 길이 생기지 않게 한다. 가에서 문서 제안을 받아들이는 길은 답 아래 카드뿐이다. 나 PR 이 검토 절과 함께 넓힌다.

### 3. 테스트 `backend/src/test/java/com/bifos/assistant/memory/KnowledgeCollectionTest.java`

- `knowledge` 를 붙이지 않은 에이전트의 `ContextAssembler` 조립 색인에 그 사용자의 지식 문서가 있고, 같은 에이전트로 도는 다른 사용자(같은 그룹)의 조립과 문서 목록에는 없다.
- 관리자 `replace` 가 `knowledge` 를 붙이거나 떼지 않고 기록을 남기지 않는다.
- `MemoryService.create` 의 `GROUP`, `USER` 지식 거절. `memory_remember` 의 `knowledge` 거절은 phase 04 의 도구 테스트가 본다.
- 지식 문서는 다른 문서처럼 색인 층에 들어가 예산과 빠진 항목 표시를 그대로 받는다. 예산 판정은 바꾸지 않아 기존 `ContextAssemblerTest` 의 예산 사례가 지킨다.
- 다른 사용자의 지식 문서와 문서 제안을 `documentFor` 로 읽으면 `MEMORY_NOT_FOUND` 이고, `memory_search` 와 `memory_read` 는 그 문서를 내지 않는다.

## 검증

```bash
cd backend && ./gradlew test --tests '*KnowledgeCollectionTest' --tests '*AgentMemoryCollection*' --tests '*MemoryCollectionServiceTest' --tests '*ContextAssemblerTest' --tests '*AgentMemorySettingTest' --tests '*MemoryCollectionStoredValueTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/agent/application/dto/AgentMemoryGrants.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/agent/application/AgentMemoryCollectionService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/domain/MemoryCollection.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/application/MemoryCollectionService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/application/MemoryService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpMemoryRemember.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/memory/KnowledgeCollectionTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/agent/AgentMemoryCollectionServiceTest.java` | 수정 (개인 지식을 늘 받는다) |
| `backend/src/test/java/com/bifos/assistant/memory/AgentMemorySettingTest.java` | 수정 (목록 끝의 개인 지식) |
| `backend/src/test/java/com/bifos/assistant/memory/MemoryCollectionServiceTest.java` | 수정 (목록 끝의 개인 지식) |
| `backend/src/test/java/com/bifos/assistant/memory/application/MemoryCollectionStoredValueTest.java` | 수정 (목록 끝의 개인 지식) |
