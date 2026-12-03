# Phase 03. 지식 문서를 쓰고 제안하고, 받아들이면 key 를 넘긴다

**Execution profile**: standard

## 목표

`memory` 모듈에 모델이 지식 문서를 바로 쓰거나 제안하는 서비스와, 고치기와 보관 제안을 받아들일 때 새 문서가 옛 문서의 key 를 넘겨받는 대체를 만든다.

**범위 외**: MCP 도구 정의와 인자 검사(phase 04), 화면(나 PR).

## 컨텍스트

**요구사항**: REQ2, REQ3, REQ6(도구 쪽 보관)

**근거 문서**: `docs/features/proactive/personal-knowledge/design.md` 의 "모델이 지식 문서를 쓰는 길", "고치기 제안과 대체", "보관", "실패와 일관성"

- 기억의 제안과 대체는 `MemoryCaptureService.create`, `MemoryReplacements`, `memory_capture.replaced_memory_ids`, `base_revision` 을 본뜬다.
- 문서 key 의 유일 색인 `uk_memory_user_document(owner_user_id, collection, document_key)` 은 상태와 상관없이 걸린다. 그래서 고치기와 보관 제안은 key 를 비우고, 거절한 새 문서 제안은 key 를 비워 그 key 를 다시 쓸 수 있게 한다.
- `Memory.supersededByMemoryId` 는 엔티티가 쓰지 않는다. 대체와 key 옮기기는 저장소의 조건부 네이티브 UPDATE 로 한다. 엔티티를 그 뒤 다시 고치지 않으므로 dirty checking 이 key 를 되쓰지 않는다.

## 의도 메모

- 같은 문서를 두 고치기 제안이 대신하려 하면 먼저 받아들인 것이 이긴다. 다음 것은 대신할 것이 없어 key 없이 받아들여진다(설계 "실패와 일관성").
- 같은 제안을 바로 저장 조건에서 다시 받아도 받아들이지 않고 "같은 제안이 이미 있다" 로 답한다. 기억과 달리 문서 제안은 카드에서 받아들인다. 받아들인 제안을 되돌리는 기록 모양을 새로 만들지 않기 위해서다.
- "고쳐서 받아들이기" 는 문서 제안에 두지 않는다. 문서는 `/memory` 의 문서 편집이 고친다.
- 옛 문서가 받아들이기 전에 지워졌거나 대체됐으면 새 문서는 key 없이 받아들여진다. 그 문서를 화면에서 어떻게 보일지는 나 PR 이 정한다. 가는 카드에 따로 알리지 않는다.
- `MemoryCaptureKind` 를 읽는 곳은 `MemoryCaptureService`(되돌리기), `MemoryReplacements`(`PROPOSED` 만 본다), `DeployCheckCleaner`, 웹 `memory-capture-api.ts`(phase 05) 다. `MemoryCapture` 와 저장소는 값을 나누어 읽지 않는다.
- 평가 대화 정리(`DeployCheckCleaner`)는 `ARCHIVED` 를 `UPDATED` 처럼 앞 revision 으로 되돌린다. 지우면 평가 전에 있던 문서가 사라진다.

## 작업 항목

### 1. 엔티티와 종류

- `Memory.asDocument(String documentKey)`: 넣기 전 새 줄을 문서로 바꾼다.
- `MemoryCaptureKind.ARCHIVED`. `MemoryCaptureService.undo` 와 `undoUpdates` 는 `UPDATED` 와 같게 앞 revision 으로 돌린다.

### 2. `memory/application/KnowledgeDocuments.java` 신규

- `write(CurrentUser, KnowledgeWriteRequest)`: `memoryId` 가 없으면 새 문서, 있으면 그 문서 고치기. 바로 저장 조건(부르는 쪽 판정 `direct`)이고 제목과 본문이 민감해 보이지 않으면 바로 쓴다(`CREATED`, `UPDATED`). 아니면 제안(`PROPOSED`). 결과는 `KnowledgeResult` 와 그 `Outcome`.
- `archive(CurrentUser, KnowledgeArchiveRequest)`: 바로 저장이면 `retrieval` 을 `ARCHIVE` 로 바꾸는 revision(`ARCHIVED`), 아니면 옛 문서의 제목과 본문으로 `ARCHIVE` 새 문서 제안.
- 한 실행의 기록 상한은 `MemoryCaptureService.PER_EXECUTION_MAX` 를 함께 센다.
- 새 문서의 key 가 같은 주인의 받아들인 지식 문서에 이미 있으면 쓰지 않고 `KEY_EXISTS` 와 그 번호를 낸다. 도구는 "그 문서를 memory_id 로 고친다" 고 알린다. 같은 key 의 제안이 있으면 `ALREADY_PROPOSED` 다.
- `memoryId` 는 주인의 받아들인 `knowledge` 문서이고 대체되지 않았어야 한다. 남의 문서, 일반 기억 항목, 다른 collection 문서는 `TARGET_NOT_FOUND` 다.
- 결과: `CREATED`, `UPDATED`, `ARCHIVED`, `PROPOSED`, `UPDATE_PROPOSED`, `ARCHIVE_PROPOSED`, `ALREADY_KNOWN`, `ALREADY_PROPOSED`, `REJECTED_BEFORE`, `KEY_EXISTS`, `TARGET_NOT_FOUND`, `ALREADY_ARCHIVED`, `TOO_MANY`, `ENCRYPTION_UNAVAILABLE`.

### 3. 받아들이기와 되돌리기

- `MemoryService.accept`, `reject` 가 `knowledge` 의 `DOCUMENT` 제안도 받는다(`PROPOSED` 일 때만).
- `MemoryReplacements.onProposalAccepted` 가 문서면 `supersedeDocument`: 옛 문서가 주인의 받아들인 지식 문서이고 대체되지 않았으면 옛 key 를 비우고 대체를 채운 뒤 새 문서에 그 key 를 준다.
- `MemoryRepository.releaseSupersededBy(Memory newer)`: 지금 `clearSupersededBy` 세 호출부(거절, 지우기, 받아들임 되돌리기)를 대신한다. 새 문서가 문서이고 제안이 아니면 새 문서의 key 를 먼저 비우고, 그것이 대신한 옛 문서에 돌려준 뒤 대체를 비운다.
- 저장소 `MemoryRepository`: `supersedeDocument`, `assignDocumentKey`, `clearDocumentKey`, `restoreDocumentKey` 와 세 호출부가 쓰는 기본 메서드 `releaseSupersededBy`.

### 4. 테스트 `backend/src/test/java/com/bifos/assistant/memory/KnowledgeDocumentsTest.java`

- 바로 쓴 새 문서가 그 사용자 조립 색인에 있고, 되돌리면(`undo`) 없다.
- 새 문서 제안은 받아들이기 전 조립에 없고, 받아들이면 있다. 거절하면 같은 key 로 다시 제안할 수 있다.
- 고치기 제안: 받아들이기 전 조립에 옛 문서만, 뒤에는 새 문서만 있고 key 가 새 문서로 갔다. 그 사이 옛 문서가 고쳐졌으면 409. 새 문서를 지우면 옛 문서가 key 와 함께 돌아온다.
- 보관: 바로 보관한 문서가 조립에서 빠지고 `undo` 하면 돌아온다. 보관 제안을 받아들이면 key 를 가진 `ARCHIVE` 문서가 남고 조립에 없다.
- 보관 제안을 받아들이기 전에는 옛 문서가 조립에 그대로 있다.
- 같은 문서를 대신하는 두 고치기 제안: 먼저 받아들인 것이 key 를 갖고, 다음 것은 key 없이 받아들여지며 옛 문서는 조립에 다시 들어가지 않는다.
- `KEY_EXISTS`, 남의 문서와 일반 기억 항목의 `TARGET_NOT_FOUND`.
- `proposalsOf` 에 문서 제안이 없다.
- 바로 저장 조건이어도 민감해 보이는 글은 제안이다. 상한 3 을 넘으면 `TOO_MANY`.

## 검증

```bash
cd backend && ./gradlew test --tests '*KnowledgeDocumentsTest' --tests '*MemoryCaptureServiceTest' --tests '*MemoryServiceTest' --tests '*MemoryReplacements*' --tests '*DeployCheckCleaner*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/memory/domain/entity/Memory.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/domain/type/MemoryCaptureKind.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/application/KnowledgeDocuments.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/memory/application/dto/KnowledgeWriteRequest.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/memory/application/dto/KnowledgeArchiveRequest.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/memory/application/dto/KnowledgeResult.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/memory/application/MemoryReplacements.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/application/MemoryService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/application/MemoryCaptureService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/application/MemoryRevisionWriter.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/infra/MemoryRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/quality/application/DeployCheckCleaner.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/memory/KnowledgeDocumentsTest.java` | 신규 |
