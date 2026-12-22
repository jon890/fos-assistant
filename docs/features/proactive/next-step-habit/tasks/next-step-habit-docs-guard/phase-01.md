# Phase 01. 습관 문서를 따로 남기고 정비 규칙에서 지키기

**Execution profile**: standard

## 목표

`next-step-` 로 시작하는 key 의 습관 문서가 다른 문서에 섞이지 않고 새로 만들어지며, 정비 규칙에 보관되지 않게 한다.

**범위 외**: 사람이 없는 실행에서 빼기(PR 2), 공통 지침 절과 품질 묶음(PR 3). 하루 정리는 이번에도 습관 문서를 볼 수 있다.

## 컨텍스트

- `MemoryTopics`(backend/core `memory/domain`)가 주제 문서 판정을 갖는다. 기억 항목의 `KEY_PREFIX = "memory-"` 와 `reservedKey` 와 같은 방식으로 앞머리를 둔다.
- `MemoryMaintenanceJob.runFor` 가 `active` 목록을 만들어 `MemoryMaintenanceRules.archive` 와 `dedup` 에 넘긴다.
- `MemoryTopicSimilarity.similarTo` 는 document_key 를 받지 않는다. 호출자는 `McpSimilarTopics.refuse` 이고 그 호출자는 `McpKnowledgeTools.write`(key 있음)와 `McpMemoryRemember`(key 없음)다.
- `KnowledgeDocuments.create` 는 같은 collection 의 같은 key 문서가 받아들인 상태면 번호와 함께 `KEY_EXISTS` 를 낸다. 번호가 null 이면 `McpKnowledgeTools.resultOf` 가 다른 document_key 를 안내한다.

**요구사항**: REQ1, REQ5, REQ9

**근거 문서**: `docs/features/proactive/next-step-habit/spec.md`, `docs/features/proactive/next-step-habit/design.md`

## 의도 메모

- 상태(제안, 멈춤)는 서버가 해석하지 않는다. key 앞머리만 본다.
- 보관한 문서는 되살리지도 고치게 하지도 않는다. 내용과 상태는 그대로 둔다.

## 작업 항목

### 1. 앞머리 판정과 정비 규칙

`MemoryTopics` 에 `NEXT_STEP_KEY_PREFIX = "next-step-"` 와 `nextStepHabit(String documentKey)` 를 둔다.
`MemoryMaintenanceJob.runFor` 가 `active` 에서 습관 문서를 뺀다. `MemoryMaintenanceRules.RULE_VERSION` 을 3 으로 올린다.

### 2. 비슷한 문서 비교 후보

`MemoryTopicSimilarity.similarTo` 와 `McpSimilarTopics.refuse` 에 `documentKey`(null 허용)를 더한다. 후보는 새 글과 같은 쪽(습관 문서인지)만 남긴다.

### 3. 보관한 key 다시 쓰기

`KnowledgeDocuments.create` 에서 같은 key 의 받아들인 문서가 보관 상태면 번호 없이 `KEY_EXISTS`. `replaces` 로 그 문서를 합쳐 대신하는 지금 예외는 유지한다.

### 4. 테스트와 문서

`McpMemorySimilarTest`: 비슷한 일반 문서가 있어도 습관 문서는 첫 호출에서 생성, 비슷한 습관 문서가 있으면 새 습관은 `similar_found`, 비슷한 것이 습관 문서뿐이면 일반 문서와 기억은 돌려보내지 않는다.
`MemoryMaintenanceTest`: 같은 조건의 일반 문서는 보관되고 습관 문서는 남는다, 제목과 본문이 같은 습관 문서 둘은 DEDUP 되지 않는다, `ruleVersion` 기대값 3.
`KnowledgeDocumentsTest`: 보관한 key 는 번호 없는 `KEY_EXISTS`, 옛 문서는 그대로, 다른 key 로는 생성.
`MemoryProfileHoldReadsTest`: `similarTo` 호출에 인자를 맞춘다.
`docs/features/memory/memory/flow.md`(지식 문서, 비슷한 주제, 정비 루프), `memory-capture-rules/spec.md` REQ7, `memory-capture-rules/design.md`("비슷한 주제 막기", "자동 보관")를 고친다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew test --tests '*MemoryMaintenanceTest' --tests '*McpMemorySimilarTest' --tests '*KnowledgeDocumentsTest' --tests '*McpKnowledgeToolTest' --tests '*McpMemoryToolTest'
orch slot heavy -- node scripts/dev/check-local.ts --fast
```

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1 | 가계부에 관한 다른 지식 문서가 있고, 같은 글을 일반 key 로 쓰면 `similar_found` 가 난다 | 대화에서 `next-step-` key 로 습관을 남기라고 말한다. 3번 | 3번 모두 첫 `knowledge_write` 에서 생성되고 `similar_found` 가 없으며 다른 문서는 그대로다 | 브랜치 전용 로컬 슬롯, Claude | worker | push 뒤 Claude 준비됨 통지(로컬 스택의 Claude 고정 확인) | PR 전 |
| REQ9 | 보관한 습관 문서가 있다 | 보관한 문서의 `document_key` 를 지정해 다시 남기라고 말한다. 3번 | 첫 호출은 번호 없는 `KEY_EXISTS`, 다시 부른 호출이 `next-step-` 의 다른 key 로 생성, 옛 문서는 보관 그대로다 | 브랜치 전용 로컬 슬롯, Claude | worker | push 뒤 Claude 준비됨 통지(로컬 스택의 Claude 고정 확인) | PR 전 |
| REQ5 | 90일 지났고 부정 단추가 눌린 습관 문서와 같은 글 문서 | 정비 작업 테스트를 돌린다 | 습관 문서는 보관되지 않는다 | 통합 테스트(H2) | worker | 없음 | PR 전 |

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/memory/domain/MemoryTopics.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/maintenance/application/MemoryMaintenanceJob.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/maintenance/application/MemoryMaintenanceRules.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/MemoryTopicSimilarity.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/KnowledgeDocuments.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpSimilarTopics.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpKnowledgeTools.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpMemoryRemember.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/memory/MemoryMaintenanceTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/mcp/McpMemorySimilarTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/memory/KnowledgeDocumentsTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/memory/MemoryProfileHoldReadsTest.java` | 수정 |
| `docs/features/memory/memory/flow.md` | 수정 |
| `docs/features/memory/memory-capture-rules/spec.md` | 수정 |
| `docs/features/memory/memory-capture-rules/design.md` | 수정 |
