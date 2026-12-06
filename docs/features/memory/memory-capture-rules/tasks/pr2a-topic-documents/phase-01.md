# Phase 01. 모든 주제 문서에 key 를 준다

**Execution profile**: standard

## 목표

기억 항목도 지식 문서처럼 `document_key` 를 가져 `[[key]]` 로 가리킬 수 있게 한다.

**범위 외**: 합치기의 key 넘겨받기와 옛 key 고쳐 쓰기(PR2b).

## 컨텍스트

**요구사항**: REQ9

**근거 문서**: `docs/features/memory/memory-capture-rules/design.md` 의 "주제 문서 한 꼴(PR2)" 의 key 절, "책임과 경계" 의 주제 문서의 범위

- 주제 문서는 `scope = USER`, `status = ACCEPTED`, `entry_type` 이 `MEMORY` 이거나 `knowledge`/`task-knowledge` collection 의 `DOCUMENT` 인 줄이다. 판정은 `MemoryQueries` 한 곳에 둔다
- 유일 제약은 `uk_memory_user_document (owner_user_id, collection, document_key)` 다
- `MemoryService.java` 와 `Memory.java` 는 파일 길이 상한 500 줄에 닿아 있다. 더하는 줄만큼 같은 파일에서 줄인다

## 의도 메모

- key 를 넣는 자리는 `MemoryTexts.insert`(새 개인 기억 모두)와 `MemoryService.accept`(받아들인 제안)다. 도구마다 넣으면 화면의 새 기억이 빠진다
- `[[key]]` 풀이는 개인 맥락 주제 문서만 보고, 같은 key 가 collection 마다 여럿이면 번호가 작은 것을 고른다
- 마이그레이션이 건너뛴 줄은 `memory_remember` 가 그 줄을 고칠 때 `memory-<번호>-<무작위 6자>` 를 받는다
- MySQL 은 고치는 테이블을 같은 문장의 하위 질의로 읽지 못한다(1093). 겹침 검사는 파생 테이블로 감싼다

## 작업 항목

### 1. 마이그레이션 `V20261206142726__memory_topic_keys.sql`(DML)

key 없는 `USER`, `ACCEPTED`, `MEMORY`, 대체되지 않은 줄에 `memory-<id>` 를 넣는다. 같은 주인과 collection 에 그 key 가 있으면 건너뛴다.

### 2. `MemoryTopicKeys`(신규, `memory.application`)

`ensure(Memory)` 가 주제 문서인 기억 항목에 key 가 없으면 `memory-<id>` 를, 겹치면 무작위 꼬리를 붙인 key 를 준다. `reserved(String key)` 는 `memory-` 접두를 판정한다. `Memory.assignTopicKey(String)` 를 더한다.

### 3. key 거절과 `[[key]]` 풀이

- `knowledge_write` 의 새 key 와 `POST /api/v1/memory-documents` 가 `memory-` 로 시작하는 key 를 모양 오류로 거절한다
- `KnowledgeDocuments.appendixOf` 가 지식 문서만이 아니라 요청자의 개인 맥락 주제 문서(기억 포함) 본문을 풀고, 대상도 그 실행이 읽을 수 있는 개인 맥락 주제 문서 전체에서 key 로 찾는다

### 4. 테스트

`MemoryTopicKeyTest`(신규, app): `memory_remember` 의 새 줄과 화면의 새 기억이 key 를 받고, 받아들인 제안도 key 를 받으며, 겹친 key 는 꼬리를 받는다. `memory-` key 의 지식 문서 쓰기와 문서 API 거절. 이름(제목)을 바꿔도 `[[memory-<번호>]]` 가 풀리고 읽을 수 없는 문서는 "없음" 이다. 마이그레이션 SQL 을 H2 에 돌려 겹치는 key 를 건너뛰는지 본다.

## 검증

MySQL 의 1093 오류는 H2 에서 나지 않는다. 마이그레이션의 MySQL 확인은 PR CI 의 `backend-mysql` 결과로 본다(로컬에서 돌리지 않는다).

```bash
cd backend && orch slot heavy -- ./gradlew :app:test --tests 'com.bifos.assistant.memory.MemoryTopicKeyTest' --tests 'com.bifos.assistant.memory.KnowledgeDocumentsTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/resources/db/migration/V20261206142726__memory_topic_keys.sql` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/MemoryTopicKeys.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/memory/domain/entity/Memory.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/infra/MemoryQueries.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/MemoryTexts.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/MemoryService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/MemoryCaptureService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/KnowledgeDocuments.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/memory/MemoryTopicKeyTest.java` | 신규 |
