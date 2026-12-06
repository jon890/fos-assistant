# Phase 01. 합친 옛 문서를 지우기 대기로 두고 확정 때 지운다

**Execution profile**: standard

## 목표

`memory_remember` 와 `knowledge_write` 의 `replaces` 가 옛 문서를 대체 칸 대신 지우기 대기(`FORGOTTEN`)로 바꾸고, 되돌리기 시간이 끝나면 옛 문서를 지운다.

**범위 외**: 하루 정리 트리에서 `replaces` 가 제안 줄을 받는 것(phase 04), 화면의 합치기 되돌리기 단추(PR2c).

## 컨텍스트

**요구사항**: REQ8

**근거 문서**: `docs/features/memory/memory-capture-rules/design.md` 의 "합치기(PR2)", "바로 지우기와 되돌리기(PR1)" 의 지우기 대기와 확정, `docs/adr/ADR-20261204-memory-topic-document.md`

- 지금 합치기는 `MemoryReplacements.supersede` 가 옛 줄의 `superseded_by_memory_id` 를 채운다. 이 칸은 새로 쓰지 않는다. 이 기능 전에 찬 줄은 그대로 두고 `MemoryForgetting.supersededChain` 이 지금처럼 다룬다
- 지우기 대기의 기록, 되돌리기, 확정은 `MemoryForgetting` 이 갖는다(`toForgotten`, `restore`, `erase`, `settleCaptured`, `settleExpired`)
- 버전 기록 `memory_revision.reason` 칸이 있다(`MemoryRevision.of(..., reason, at)`)

## 의도 메모

- 옛 줄이 어느 합치기의 대기인지는 그 줄의 `FORGOTTEN` 버전의 까닭 `merged:<새 번호>` 로 안다. 기록의 `replaced_memory_ids` 는 JSON 글이라 줄 번호로 찾을 수 없다. 대체 칸을 다시 쓰는 안은 설계가 막았다
- 합치기 기록(`CREATED` 이고 `replaced_memory_ids` 가 있다)의 되돌리기 가능 여부는 대화 지우기와 같은 규칙(24시간, 같은 대화의 뒤 사용자 메시지)이다
- 남은 제안을 받아들일 때 옛 줄을 대신하던 동작(`onProposalAccepted`)과 거절 때 옛 줄을 다시 쓰이게 푸는 동작(`releaseSupersededBy`)을 없앤다. 같은 글의 제안을 받아들이는 바로 저장은 합치기를 하지 않고, 이번 호출의 `replaces` 는 대신하지 못한 번호로 알린다

## 작업 항목

### 1. `MemoryReplacements` 를 새 합치기로 바꾼다

- `replaceable` 판정: 요청자의 `USER` 범위 쓰는 중 주제 문서(`MEMORY` 나 `DOCUMENT`, `ACCEPTED`, 대체 칸 빈 줄, 풀림)이고 새 문서와 같은 collection 이며 `access.allows` 이고 새 문서가 아니다
- `merge(user, access, Memory created, ids)`: 각 옛 줄을 쓰기 잠금으로 읽어 다시 판정하고, 새 문서의 key 가 옛 key 와 같으면 옛 key 를 먼저 비운다. `MemoryForgetting.forgetMerged(userId, old, newId, at)` 로 대기로 바꾸고 출처 표시를 새 문서로 옮긴다. 실제로 대기로 바꾼 번호를 낸다
- `onProposalAccepted`, `requireUnchangedTarget`, `stillReplaceable`, `supersedeDocument` 를 지운다. `MemoryRepository` 의 `supersede`, `supersedeWithin`, `supersedeDocument`, `findIdsSupersededBy`, `clearSupersededBy`, `releaseSupersededBy` 와 그 주석을 지운다

### 2. `MemoryForgetting` 에 합친 옛 줄의 대기를 더한다

- 합치기 대기의 일은 새 클래스 `memory/application/MemoryMerges.java` 에 둔다. `MemoryForgetting`(492줄)과 `MemoryService`(500줄)가 파일 길이 상한에 닿았다. `MemoryForgetting` 은 대기 기록(`toForgotten`), 되돌리기(`restore`), 지우기(`erase`)를 패키지 안에 열어 `MemoryMerges` 가 쓴다
- `forgetMerged`: `toForgotten` 과 같고 버전 까닭에 `merged:<새 번호>` 를 적는다
- `pendingOfMerge(Memory)`: 줄이 `FORGOTTEN` 이고 그 대기 버전(`revision - 1`)의 까닭이 `merged:` 로 시작한다. `pendingOfCapture` 를 쓰는 `settleIfCaptured` 가 이 대기도 확정한다(같은 글, 같은 key 다시 쓰기). `undoByProvenance` 는 이 줄을 되돌리지 않는다
- `undoMerge(user, MemoryCapture)`: 되돌리기 시간 안이고 새 문서가 기록 뒤 바뀌지 않았으면 그 합치기 대기인 옛 줄을 `ACCEPTED` 로 돌리고, 새 문서가 넘겨받은 key 를 돌려준 뒤 새 문서를 값 없는 버전으로 지운다(`erase`). 그 밖은 409
- `settleMergedOf(newId)`: 그 새 문서의 합치기 대기인 옛 줄을 모두 확정한다. 확정(`erase`)할 때 옛 key 가 남아 있으면 그 사용자의 다른 개인 주제 문서 본문의 `[[옛 key]]` 를 새 문서의 key 로 고치고 버전을 남긴다(`MemoryRevisionWriter.revise`, 출처 표시는 그대로)
- `settleCaptured` 와 `settleExpired` 가 합치기 기록(`CREATED` 이고 replaced 있음, 되돌리지 않음)도 같은 규칙으로 확정한다. 24시간이 지난 대기 줄은 지금의 `findForgottenIdsBefore` 가 이미 덮는다
- `undoable(MemoryCapture, now)` 를 합치기 기록에도 쓴다
- `forget` 이 지우는 문서가 합치기 대기의 새 문서면 `settleMergedOf` 를 먼저 부른다

### 3. `MemoryCaptureService` 와 `KnowledgeDocuments`

- `MemoryCaptureService.create` 가 `replacements.merge` 를 부른다. `removeCreated` 는 합치기 기록이면 `forgetting.undoMerge` 로 간다. `capturesOf` 의 `undoable` 은 합치기 기록이면 `forgetting.undoable` 이다. 제안 상태 줄(`PROPOSED` 기록)은 대화 기록에서 뺀다. `existingOutcome` 은 합치기를 하지 않고 replaced 를 비운다
- `KnowledgeWriteRequest` 에 `replaces`(번호 1~10)를 더하고 `KnowledgeDocuments.create` 가 같은 `merge` 를 부른다. 결과에 대신한 번호를 낸다
- `mcp` 의 `McpKnowledgeTools` 도구 정의와 인자 파싱에 `replaces` 를 더하고, 결과 글에 대신한 번호와 대신하지 못한 번호를 알린다(`McpMemoryRemember.replacedText` 와 같은 꼴)
- `MemoryService.deleteLocked` 가 지우기 전에 `forgetting.settleMergedOf(id)` 와 대체 사슬의 옛 줄 지우기를 부른다. `MemoryRevisionWriter.beforeDelete` 의 `releaseSupersededBy` 를 지운다

### 4. 이 phase 를 검증하는 `backend/app/src/test/java/com/bifos/assistant/memory/MemoryMergeTest.java`

- 기억 둘 합치기 뒤 옛 둘이 목록, 조립, `memory_search` 에 없음
- 되돌리면 옛 둘이 `ACCEPTED`, 새 문서 없음, 넘겨받은 key 가 옛 문서로 돌아감
- 같은 대화에 메시지를 보낸 뒤나 24시간 뒤 되돌리기는 409, 시간 정리 뒤 옛 줄 없음과 버전 값 빈 값, 다른 문서의 `[[옛 key]]` 가 새 key 로 고쳐짐
- 합친 문서를 화면 API 로 지우면 옛 줄도 지워짐
- `knowledge_write` 의 `replaces` 와 key 넘겨받기
- 다른 collection, 남의 문서, 대기 줄은 대신하지 못함

기존 테스트 가운데 대체 칸을 기대하는 것(`McpMemoryReplacesToolTest`, `MemoryServiceTest`, `KnowledgeDocumentsTest` 의 제안 합치기, `MemoryProvenanceForgetTest` 의 합친 옛 기억)을 새 동작에 맞추고, `MemoryReplacements` 와 함께 `core/src/test/.../MemoryReplacementsTest.java` 를 지운다. `MemoryForgetting.settle(id)` 가 합친 옛 줄이면 합치기 확정(`[[옛 key]]` 고치기 포함)으로 보낸다. 시간 정리, 다시 기억하기, 관리자 확정이 모두 이 길을 탄다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :app:test --tests '*MemoryMergeTest' --tests '*MemoryForgettingTest' --tests '*MemoryProvenanceForgetTest' --tests '*KnowledgeDocumentsTest' --tests '*McpKnowledgeToolTest' --tests '*MemoryServiceTest'
cd backend && orch slot heavy -- ./gradlew checkstyleMain checkstyleTest
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/memory/application/MemoryReplacements.java` | 삭제 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/MemoryForgetting.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/MemoryCaptureService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/KnowledgeDocuments.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/MemoryService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/MemoryRevisionWriter.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/dto/KnowledgeWriteRequest.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/dto/KnowledgeResult.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/infra/MemoryRepository.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpKnowledgeTools.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/MemoryMerges.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/dto/CapturedMemory.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/chat/MemoryCaptureForgetApiTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/memory/MemoryMergeTest.java` | 신규 |
| `backend/app/src/test/java/com/bifos/assistant/memory/MemoryForgettingTest.java` | 수정 |
