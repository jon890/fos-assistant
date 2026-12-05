# Phase 01. 대기 글에 이어 하기 표시 칸을 두고 취소하면 사건을 낸다

**Execution profile**: deep

## 목표

다시 시키는 글이 기본 대화의 대기 줄을 지나 사용자 메시지가 될 때까지, 어느 브리핑 답의 어느 항목에서 왔는지(`resume`)를 들고 가게 한다.
대기 말풍선을 취소하면 그 표시를 담은 사건을 내어 위층(`task`)이 [이어 하기] 표시를 비울 수 있게 한다.

**범위 외**: 기록 구역을 만드는 포트와 그 구현(phase-04), 이어 하기 API(phase-03, phase-04).

## 컨텍스트

**요구사항**: REQ7

**근거 문서**: `docs/features/proactive/resume-yesterday/design.md` 의 "다시 시키기(PR2)" 4, 5, 7번, `backend/docs/data-schema.md` 의 `conversation.pending_messages`

- 대기 글은 `PendingMessage`(`backend/src/main/java/com/bifos/assistant/chat/conversation/domain/PendingMessage.java`)이고, 지난 선택 카드의 답이 `replyMessageId` 칸을 같은 길로 들고 간다. 이 phase 는 같은 자리에 `resume` 칸을 더한다.
- 저장은 `PendingMessageStore.encode/decode` 의 `StoredItem`, `StoredSteerItem`(둘 다 `@JsonInclude(NON_NULL)`)이다. 칸이 비면 쓰지 않으므로 옛 줄과 호환된다. 버전은 올리지 않는다.
- 합친 글을 메시지로 저장할 때 글마다 경계는 `SentParts.Part`(`chat_message.sent_parts`)이고 `PendingMessages.questionParts()` 가 만든다. `resume` 도 같은 칸으로 옮긴다. 다시 만들기(regenerate)도 저장된 `sentParts` 에서 같은 값을 읽는다.
- 대기 줄에 더하는 입구는 `PendingMessageService.enqueue(...)` 이다. 다시 시키는 글은 끼워 넣지 않고(steer 아님) `replyMessageId` 도 없다.
- 층 순서는 `backend/src/test/java/com/bifos/assistant/architecture/SubFeatureOrder.java` 의 chat 하위 기능 순서(`conversation` < ... < `reply` < ... < `turn` < `nextturn`)다. 사건 DTO 는 `chat.nextturn.application.dto` 에 둔다(`task` 가 받는다).

## 의도 메모

- `resume` 칸 값은 새 record `ResumeRef(Long messageId, String itemId)`(`chat.conversation.domain`)다. 브리핑 답 메시지 번호와 결과 블록 항목 번호(`r1`)다. 사용자 글은 담지 않는다.
- 취소 사건은 줄을 바꾸는 트랜잭션이 커밋된 뒤 낸다. `PendingMessageStore.change` 가 끝난 다음 줄에서 `ApplicationEventPublisher.publishEvent` 를 부르면 된다. 사건을 받은 쪽이 실패해도 취소는 그대로다.
- 사건은 동기 `@EventListener` 가 받으므로 받는 쪽 예외가 취소 API 까지 올라간다. 받는 쪽(phase-04)이 예외를 잡아 로그만 남긴다. 여기서는 발행을 `try/catch` 로 감싸 로그만 남기고 취소 응답은 그대로 둔다.
- 대기 메시지 turn 이 메시지 저장 전에 실패하면 지금처럼 줄이 멈추고 글이 남는다(`NextTurnDispatcher.holdUnsent`). 사용자가 그 글을 취소하면 이 사건이 표시를 비운다. 따로 사건을 더하지 않는다.

## 작업 항목

### 1. `ResumeRef` 와 대기 글의 칸

- 신규 `backend/src/main/java/com/bifos/assistant/chat/conversation/domain/ResumeRef.java`: `record ResumeRef(Long messageId, String itemId)`. 생성자는 검증하지 않고 `boolean complete()`(둘 다 있음)를 둔다. 저장된 칸이 반쯤 깨졌으면 읽는 쪽이 그 칸만 null 로 버린다. 생성자에서 던지면 대기 줄 전체가 `UnreadablePendingMessagesException` 으로 읽히지 않는다.
- `PendingMessage` 에 마지막 칸 `ResumeRef resume` 를 더한다. 기존 생성자(5인자, 6인자, 3인자)는 `resume = null` 로 위임한다. `withSteering` 이 칸을 보존한다.
- `PendingMessages.append(String content, Instant now, Long replyMessageId, ResumeRef resume)` 를 더하고 기존 `append` 는 위임한다. `questionParts()` 가 `item.resume()` 를 `SentParts.Part` 로 옮긴다. `prependCarried` 와 `withSteering` 이 칸을 보존하는지 확인한다.
- `PendingMessageStore` 의 `StoredItem`, `StoredSteerItem` 에 `ResumeRef resume` 칸을 더하고 encode/decode 가 읽고 쓴다. decode 는 `complete()` 가 거짓인 칸을 null 로 읽는다.

### 2. `SentParts`

- `SentParts.Part` 에 `ResumeRef resume` 칸을 더한다(`@JsonInclude(NON_NULL)` 그대로). 기존 3인자, 4인자 생성자는 위임한다.
- 실제 저장은 private `StoredPart` 와 `encode`/`decode` 다. `StoredPart` 에 같은 칸을 더하고 읽고 쓴다. 깨진 칸은 null 로 읽는다.
- 새 메서드 `List<ResumeRef> resumes()`: 줄 순서로 `resume` 이 있는 글의 값이다.

### 3. `PendingMessageService`

- 새 메서드 `PendingQueue enqueueResume(CurrentUser user, Long conversationId, String text, ResumeRef resume)`: `enqueue` 와 같은 상한, 잠금, 발행, `dispatcher.tryNext` 를 거치고 끼우기와 `replyMessageId` 는 쓰지 않는다. 기존 5인자 `enqueue` 의 본문을 `ResumeRef` 를 받는 private 메서드로 옮겨 둘이 함께 쓴다.
- `cancel` 이 줄에서 뺀 글에 `resume` 이 있으면, 줄을 바꾼 뒤 `PendingResumeCancelled(Long conversationId, Long userId, ResumeRef resume)` 사건을 낸다. 신규 `backend/src/main/java/com/bifos/assistant/chat/nextturn/application/dto/PendingResumeCancelled.java`.

### 4. 테스트

- `PendingMessagesTest`: `append(..., resume)` 뒤 `questionParts()` 의 그 글에 `resume` 이 있고, `withSteering` 이 칸을 지킨다.
- `PendingMessageStoreTest`: `resume` 이 든 줄을 encode 한 뒤 decode 하면 같은 값이다. `resume` 칸이 없는 옛 JSON 도 그대로 읽는다. `itemId` 가 빠진 깨진 `resume` 칸은 그 칸만 null 이고 줄은 읽힌다.
- `SentPartsTest`: `resume` 이 든 경계를 JSON 으로 쓰고 읽어 `resumes()` 가 그 값이다. 칸이 없는 옛 JSON 은 빈 목록이다.
- `PendingMessageServiceTest`: `enqueueResume` 이 글을 끼우지 않고 더한다. 그 글을 `cancel` 하면 `PendingResumeCancelled` 가 한 번 나오고, `resume` 이 없는 글을 취소하면 나오지 않는다(`@RecordApplicationEvents` 나 기존 테스트의 사건 확인 방식을 따른다).

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests 'com.bifos.assistant.chat.PendingMessagesTest' --tests 'com.bifos.assistant.chat.PendingMessageStoreTest' --tests 'com.bifos.assistant.chat.SentPartsTest' --tests 'com.bifos.assistant.chat.PendingMessageServiceTest'
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew checkstyleMain checkstyleTest
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/chat/conversation/domain/ResumeRef.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/conversation/domain/PendingMessage.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/conversation/domain/PendingMessages.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/conversation/domain/SentParts.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/conversation/application/PendingMessageStore.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/nextturn/application/PendingMessageService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/nextturn/application/dto/PendingResumeCancelled.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/chat/PendingMessagesTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/PendingMessageStoreTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/SentPartsTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/PendingMessageServiceTest.java` | 수정 |
