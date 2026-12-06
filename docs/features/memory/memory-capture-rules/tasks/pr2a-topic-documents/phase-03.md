# Phase 03. 한 목록, 이력, 보관과 되살리기 API

**Execution profile**: standard

## 목표

`/memory` 가 한 목록으로 그릴 응답과 이력, 모든 개인 맥락 주제 문서의 보관과 되살리기를 서버에 둔다.

**범위 외**: 화면(PR2c), 합치기 칸 `merge` 의 값(PR2b 가 채운다. 이 PR 은 늘 null), 제안 줄 빼기(PR2b).

## 컨텍스트

**요구사항**: REQ7, REQ9

**근거 문서**: `docs/features/memory/memory-capture-rules/design.md` 의 "목록, 이력, 보관 API", "보관 넓히기", `contracts/README.md` 의 API 를 바꾸는 순서

## 의도 메모

- 지금 웹의 기억 탭은 이 목록의 `ACCEPTED` 줄을 모두 그린다. 지식 문서를 목록에 더하면 문서 탭과 겹치므로, PR2c 전까지 웹 목록의 받아들인 줄(`accepted`)에만 `kind` 가 `DOCUMENT` 이거나 `collection` 이 `knowledge` 인 줄을 빼는 필터를 둔다(작은 연결). 제안 절(`proposals`)에는 걸지 않는다. 제안과 거절 줄의 `kind` 는 기억 항목이면 `TOPIC`, 지식 문서 제안이면 `TOPIC` 이고 `state` 는 `ACTIVE` 다
- 새 `/memories/{id}/archive`, `/restore` 는 본문을 받지 않는다. 문서 API 의 보관은 지금처럼 버전을 받아 검사한 뒤 같은 서비스를 부른다
- `knowledge_archive` 의 설명과 결과 글을 기억도 보관한다는 뜻으로 고친다
- PR2b 전까지 남은 제안은 화면의 검토할 기억에서 처리하므로 목록에 제안과 거절 줄을 그대로 낸다

## 작업 항목

### 1. 계약과 응답

- `MemoryView` 에 `kind`(`TOPIC`, `GROUP`, `DOCUMENT`, `ALWAYS`), `state`(`ACTIVE`, `ARCHIVED`), `key`, `summary`, `collection`, `merge`(null) 를 더한다
- `MemoryQueries.listedFor` 가 요청자의 받아들인 문서(작업 지식 제외)도 낸다
- `GET /api/v1/memories/{id}/revisions`: 버전마다 번호, 고친 때, 바뀐 까닭, 제목, 요약, 본문. `erased_at` 이 찬 버전은 값 없이 `erased: true`. 권한은 목록과 같다
- `POST /api/v1/memories/{id}/archive`, `/restore`: 주인만. 보관 전 값은 가장 최근의 `ARCHIVE` 가 아닌 버전 기록의 `retrieval`, 없으면 `SEARCH`. 요약과 출처 표시는 그대로다
- `/api/v1/memory-documents/{id}/archive`, `/restore` 는 같은 서비스를 부른다(버전 검사는 그대로)

### 2. `MemoryArchiving`(신규) 와 `knowledge_archive` 넓히기

`knowledge_archive` 가 그 에이전트가 받는 collection 의 모든 개인 맥락 주제 문서를 보관한다. 기록은 지금처럼 `ARCHIVED` 와 되돌리기다.

### 3. 테스트

`MemoryTopicListTest`(신규, app): 한 목록의 칸, 이력의 지운 버전, 보관과 되살리기(기억 줄 포함, 되살리면 요약과 함께 다음 조립에 든다), 남의 문서 404, 그룹 기억 보관 거절. `knowledge_archive` 가 기억 줄을 보관하고 되돌린다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :app:test --tests 'com.bifos.assistant.memory.MemoryTopicListTest' --tests 'com.bifos.assistant.memory.MemoryControllerTest' --tests 'com.bifos.assistant.memory.MemoryDocumentTest' --tests 'com.bifos.assistant.shared.contract.*' :core:test --tests 'com.bifos.assistant.shared.contract.*'
pnpm --dir web exec tsc --noEmit
pnpm --dir web test:browser memory.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `contracts/control-plane/memory.yaml` | 수정 |
| `contracts/changes/memory-capture-pr2a.minor.md` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/MemoryArchiving.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/KnowledgeDocuments.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/infra/MemoryQueries.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/presentation/MemoryController.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/presentation/MemoryDocumentController.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/presentation/MemoryDtos.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpKnowledgeTools.java` | 수정 |
| `web/src/components/memory/memory-list.tsx` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/memory/MemoryTopicListTest.java` | 신규 |
