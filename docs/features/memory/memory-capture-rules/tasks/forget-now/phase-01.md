# Phase 01. 지우기 대기와 확정

**Execution profile**: standard

## 목표

기억 하나를 바로 지우되 되돌리기 시간 동안 값을 들고 있다가 확정 때 줄과 이력의 값을 지우는 `memory` 모듈의 동작을 만든다.
대화 도구와 화면이 이 phase 의 메서드를 부른다.

**범위 외**: `memory_forget` 도구의 인자와 받는 조건(phase 02), 기록 API 의 되돌리기 가능 여부와 화면(phase 02, 04), 출처별 한꺼번에 지우기와 합치기의 옛 문서 대기(PR2).

## 컨텍스트

**요구사항**: REQ4

**근거 문서**: `docs/features/memory/memory-capture-rules/spec.md`, `docs/features/memory/memory-capture-rules/design.md` 의 "바로 지우기와 되돌리기", "실패와 일관성", "데이터 변경"

- 지금 `MemoryForgetting` 은 승인 카드가 부르는 지우기다(`target`, `forget(user, id, expectedRevision)`). 이 phase 에서 대화의 바로 지우기로 다시 쓴다. 승인 카드 코드(`connector/action/application/MemoryForgetRequester.java`, `MemoryForgetRunner.java`)는 phase 02 가 지우므로, 이 phase 에서는 두 클래스가 컴파일되게 옛 메서드 `target` 과 `forget(CurrentUser, Long, int)` 를 남겨 둔다.
- 버전 기록은 `MemoryRevisionWriter` 와 `MemoryRevision.of` 가 남긴다. 번호는 `(memory_id, revision)` 이고 `isNew()` 가 늘 새 줄로 넣는다.
- 기억 기록 `memory_capture` 는 `MemoryCapture.of(...)` 로 만든다. `base_revision` 은 되돌릴 때 비교하는 버전이다.
- `Memory.java` 는 498줄이고 파일 길이 상한은 500줄이다(`scripts/checks/check-file-length.mjs`). 새 상태 바꾸기는 메서드 하나로 두고 같은 파일의 빈 줄과 겹친 주석을 줄여 상한 안에 둔다.

## 의도 메모

- 지운 줄을 버전 기록에서 다시 넣는 방식은 쓰지 않는다. 처음 저장한 때, 출처 표시, 임베딩을 따로 되살려야 한다(설계 DECISION5).
- 지운 값이 남은 버전을 고르는 칸은 `memory_revision.erased_at` 하나다. 되돌리기는 지운 때 남긴 버전(`base_revision`)의 `changed_at` 과 같은 `erased_at` 만 비운다.
- 확정이 어떤 경로로 불려도 결과가 같게 만든다(다시 불러도 같다). 시간 정리, 메시지 뒤 확정, 관리자 확정, 같은 글과 같은 key 의 새 저장이 모두 같은 메서드를 쓴다.
- 이 기능 전의 옛 대체 줄(`superseded_by_memory_id` 가 지울 문서를 가리키는 줄)은 다시 쓰이게 풀지 않고 함께 대기로 바꾼다.

## 작업 항목

### 1. 마이그레이션 `backend/src/main/resources/db/migration/V20261204150017__memory_revision_erased_at.sql`

`ALTER TABLE memory_revision ADD COLUMN erased_at DATETIME(6) NULL COMMENT '...'`. 주석에 "대화의 기억 지우기가 이 버전의 값을 지웠거나 지울 때다. 확정되면 제목, 본문, 요약이 빈 값이 된다" 를 적는다. 번호는 `orch queue reserve` 로 받았다.

### 2. 상태와 종류 값

- `MemoryStatus` 에 `FORGOTTEN`(지우기 대기, 없는 줄로 본다)
- `MemoryChangeType` 에 `FORGOTTEN`(대화에서 지워 대기로 바꾸기 직전 값)
- `MemoryCaptureKind` 에 `FORGOTTEN`(전체), `FORGOTTEN_PART`(일부)와 `static boolean forgetting(kind)`

### 3. `Memory` 와 `MemoryRevision`

- `Memory.changeStatus(MemoryStatus next, Instant at)`: 상태를 바꾸고 `revision` 을 하나 올리고 `updatedAt` 을 적는다. 지우기 대기와 되돌리기에 쓴다
- `MemoryRevision` 에 `erasedAt` 칸과 읽기 메서드, 값이 빈 값이 된 버전인지(`blanked()`: `erasedAt` 이 있고 저장된 본문이 빈 글)
- `MemoryRevisionRepository` 에 bulk 쿼리 셋. `markErased(memoryId, at)`(`erased_at` 이 빈 버전에 적기), `unmarkErased(memoryId, at)`(같은 시각만 비우기), `blankErased(memoryId)`(`erased_at` 이 찬 버전의 제목과 본문을 빈 글, 요약과 `data_key_id` 를 null 로). `findErasedPendingMemoryIds(before)`(값이 아직 남은 `erased_at <= before` 버전의 기억 번호)

### 4. `MemoryForgetIntent`(`backend/src/main/java/com/bifos/assistant/memory/domain/MemoryForgetIntent.java`, 신규)

`static boolean present(String question)`. 문장마다 "기억" 과 함께 쓴 "지워", "지우", "삭제", "빼" 가 있거나, "잊어"("잊어 줘", "잊어버려") 꼴이 있으면 참이다. 바로 뒤에 금지("잊지 마", "지우지 마", "삭제하지 마")가 오면 거짓이다. "해산물 빼고 추천해 줘" 처럼 "기억" 이 없는 "빼" 는 거짓이다. 모양의 원본은 이 클래스다.

### 5. 메시지 시각 port `backend/src/main/java/com/bifos/assistant/memory/application/port/LaterUserMessages.java`(신규)와 구현

`boolean sentAfter(Long userId, Long conversationId, Instant at)`: 그 대화에 그 사용자의 `USER` 메시지가 `at` 보다 뒤에 있는가. `chat` 이 `backend/src/main/java/com/bifos/assistant/chat/conversation/application/ConversationLaterUserMessages.java`(신규)로 구현하고 `ChatMessageRepository` 에 exists 쿼리를 더한다. `UnaskedRootRuns` 를 `task` 가 구현하는 것과 같은 모양이다.

### 6. `MemoryForgetting` 다시 쓰기

결과는 `MemoryForgetOutcome` 을 새 값으로 바꾼다: `FORGOTTEN`, `FORGOTTEN_PART`, `NOT_FOUND`, `GROUP`, `NOT_READABLE`, `SECRET_REFUSED`, `ENCRYPTION_UNAVAILABLE`. 승인 카드용 옛 값(`CHANGED`, `GONE`)과 옛 메서드는 phase 02 가 카드 코드와 함께 지운다.

- `forget(CurrentUser user, MemoryAccess access, Long memoryId, String remainingContent, String remainingSummary, Long executionId, Long conversationId, boolean externalRead)`
  - 대상은 요청자의 주제 문서다. `scope = USER`, 주인이 요청자, `status = ACCEPTED`, `entry_type` 이 `SOURCE` 가 아니고, `MEMORY` 이거나 `DOCUMENT` 다. 그룹 기억이면 `GROUP`, 없거나 남의 것이거나 대기 중이면 `NOT_FOUND`, `access.allows(collection)` 가 거짓이면 `NOT_READABLE`
  - 남길 본문이 있으면 일부 지우기다. 제목, 남길 본문, 요약을 `MemorySecrets.present` 로 보고 걸리면 `SECRET_REFUSED`. `MemoryRevisionWriter.revise` 로 고치고 `FORGOTTEN_PART` 기록을 남긴다
  - 남길 본문이 없으면 전체 지우기다. 줄을 잠가 읽고 지금 값을 `FORGOTTEN` 버전으로 남긴 뒤 `changeStatus(FORGOTTEN)`. 이 문서를 가리키는 옛 대체 줄도 같은 방법으로 대기로 바꾼다. `FORGOTTEN` 기록을 남긴다
  - 두 경우 모두 지금까지의 모든 버전에 `markErased(memoryId, at)`. `at` 은 이번에 남긴 버전의 `changed_at` 이다. 기록의 `base_revision` 은 지우기 직전 버전 번호다
- `undo(CurrentUser user, MemoryCapture capture)`: 기록이 `forgetting` 종류일 때 `MemoryCaptureService.undo` 가 부른다(phase 02 가 연결). 되돌리기 시간(`undoable`)이 지났으면 409. 전체는 줄이 대기이고 버전이 `base + 1` 이면 지금 값을 버전으로 남기고 `changeStatus(ACCEPTED)`, 함께 대기로 바꾼 옛 대체 줄도 되돌린다. 일부는 버전이 `base + 1` 이고 `base` 버전이 빈 값이 아니면 그 값으로 고친다. 그 밖은 409 이고 줄이 대기가 아니면 문구가 지운 기억이라고 알린다. 끝으로 `unmarkErased(memoryId, at)`
- `boolean undoable(MemoryCapture capture, Instant now)`: `forgetting` 종류이고, 되돌리지 않았고, 24시간 안이고, 대화가 있으면 `LaterUserMessages.sentAfter` 가 거짓이다
- `settle(Long memoryId)`: 쓰기 잠금으로 읽어 대기 줄이면 값 있는 `DELETED` 버전을 지우기 시각으로 남기고 `blankErased` 뒤 줄과 그 줄을 대기로 가리키는 옛 대체 줄을 지운다(벡터 캐시 비우기). 대기가 아니면 `blankErased` 만 한다. 없으면 `blankErased` 만 한다
- `settleCaptured(Long userId, Long conversationId)`: 그 대화에서 그 사용자의 되돌리지 않은 지우기 기록(25시간 안) 가운데 그 뒤 메시지가 있는 것의 기억을 `settle`
- `settleExpired()`: `@Scheduled` 한 시간마다. 24시간이 지난 대기 줄(`updated_at`)과 값이 남은 `erased_at` 버전을 `settle`. 25시간 안의 지우기 기록 가운데 그 뒤 메시지가 있는 것도 `settle`(메시지를 남기는 다른 경로를 덮는다). 한 기억의 실패는 경고 로그로 남기고 다음으로 간다
- `settleUsers(Collection<Long> userIds)`: 그 사용자들의 대기와 값이 남은 버전을 모두 `settle` 하고 수를 낸다. 관리자 확정이 부른다(phase 02)

### 7. 대기 줄을 없는 줄로 보기

- `MemoryQueries.listedFor` 의 기억 갈래를 `status in (ACCEPTED, PROPOSED, REJECTED)` 로 고른다
- `MemoryService.requireWritableForUpdate` 와 `requireReadable` 이 대기 줄을 `MEMORY_NOT_FOUND` 로 본다
- `MemoryRepository.releaseSupersededBy` 는 바꾸지 않는다. 거절한 지식 문서 제안의 key 정리가 `!= PROPOSED` 에 기댄다. 대기 줄은 그 쿼리를 부르는 경로(받아들이기, 거절, 되돌리기)에 들어가지 않는다
- `MemoryCaptureService.create` 에서 같은 중복 키의 줄이 대기면 `MemoryForgetting.settle` 로 먼저 확정하고 flush 한 뒤 새로 만든다. `KnowledgeDocuments.create` 의 같은 key 도 같다
- `MemoryCaptureService.undo` 가 `forgetting` 종류를 `MemoryForgetting.undo` 로 넘기고, 대기 줄의 앞선 기록(`CREATED`, `UPDATED`, `ARCHIVED`) 되돌리기는 409 로 막는다
- `MemoryCaptureService.remember` 의 한 답 기록 상한은 지우기 기록을 세지 않는다(`MemoryCaptureRepository.countByExecutionIdAndKindNotIn`)

### 8. 이 phase 를 검증하는 테스트

- `backend/src/test/java/com/bifos/assistant/memory/domain/MemoryForgetIntentTest.java`(신규): "기억에서 지워", "그 기억 삭제해 줘", "잊어 줘", "잊어버려" 는 참, "잊지 마", "기억 지우지 마", "해산물 빼고 추천해 줘", "기억해 둬" 는 거짓
- `backend/src/test/java/com/bifos/assistant/memory/MemoryForgettingTest.java`(신규, H2 통합): 전체 지우기 뒤 목록(`MemoryService.readableBy`)과 조립 대상(`injectable`)과 화면 고치기에서 빠지고 버전이 오른다, 메시지 전 되돌리기 성공과 `erased_at` 비우기, 메시지 뒤와 24시간 뒤 되돌리기 409, 일부 지우기와 되돌리기, 확정 뒤 줄이 없고 모든 버전의 제목과 본문이 빈 글, 일부 지우기 확정 뒤 줄은 남고 옛 버전이 빈 글, 그룹 기억과 남의 기억과 받지 않는 collection 거절, 남길 본문의 비밀값 거절, 같은 key 의 지식 문서를 다시 쓰면 대기를 확정하고 새로 쓴다, 옛 대체 줄이 함께 대기가 되고 확정 때 지워진다, 앞선 `CREATED` 기록의 되돌리기가 409

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests 'com.bifos.assistant.memory.domain.MemoryForgetIntentTest' --tests 'com.bifos.assistant.memory.MemoryForgettingTest' --tests 'com.bifos.assistant.memory.MemoryServiceTest' --tests 'com.bifos.assistant.memory.KnowledgeDocumentsTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/resources/db/migration/V20261204150017__memory_revision_erased_at.sql` | 신규 |
| `backend/src/main/java/com/bifos/assistant/memory/domain/type/MemoryStatus.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/domain/type/MemoryChangeType.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/domain/type/MemoryCaptureKind.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/domain/entity/Memory.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/domain/entity/MemoryRevision.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/domain/MemoryForgetIntent.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/memory/infra/MemoryRevisionRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/infra/MemoryRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/infra/MemoryCaptureRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/infra/MemoryQueries.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/application/port/LaterUserMessages.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/memory/application/MemoryForgetting.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/application/dto/MemoryForgetOutcome.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/application/MemoryService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/application/MemoryCaptureService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/application/KnowledgeDocuments.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/conversation/application/ConversationLaterUserMessages.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/conversation/infra/ChatMessageRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/MemoryForgetRunner.java` | 수정(phase 02 가 지울 때까지 컴파일되게 임시 `default`) |
| `backend/src/test/java/com/bifos/assistant/context/eval/MemoryEvalFixture.java` | 수정(새 상태를 심지 않는다) |
| `backend/src/test/java/com/bifos/assistant/memory/domain/MemoryForgetIntentTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/memory/MemoryForgettingTest.java` | 신규 |
