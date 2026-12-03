# Phase 01. 대기 글로 연 질문 행에 글마다의 경계를 남기고 사건, 이력, 대기 저장 응답에 내보낸다

**Execution profile**: deep

## 목표

대기 줄의 글 여러 개를 합쳐 저장하는 `USER` 행에 글마다의 경계(`pendingId`, `length`, `sentAt`)를 `chat_message.sent_parts` 로 남기고, `user` 사건과 이력(`MessageView`)에 `parts` 로, 대기 저장 응답에 방금 더한 글 `added` 로 내보낸다. 화면이 새로 고친 뒤에도 보낸 대로 말풍선을 나누고, 대기 말풍선과 행 말풍선을 같은 글로 알아보게 하기 위해서다.

**범위 외**: 화면(phase 2, 3). 비서가 받는 글(`merged()`)과 다시 생성의 질문은 바꾸지 않는다.

## 컨텍스트

**요구사항**: REQ3, REQ8

**근거 문서**: `docs/features/chat/instant-bubble/spec.md`, `docs/features/chat/instant-bubble/design.md`("인터페이스와 데이터", "서버의 흐름", "실패와 일관성")

- 대기 줄은 `PendingMessages`(`backend/src/main/java/com/bifos/assistant/chat/conversation/domain/PendingMessages.java`)다. 새 질문 본문은 `questionText()` 로, 말풍선이 이미 있는 steer 글(`carried()`)을 빼고 `SEPARATOR`(`"\n\n"`)로 연결한다.
- `ChatService.runPendingMessages` 가 대기 줄을 한 번 읽어 `TurnIntent.Fresh(ids, carriedMessageIds, questionText)` 를 만든다. `ChatTurnRouting.saveQuestion` 이 한 트랜잭션에서 `USER` 행 저장과 대기 글 빼기를 하고, 커밋 뒤 `ChatEvent.user(...)` 와 `ChatEvent.pending(...)` 을 낸다.
- `PendingMessageService.enqueue` 는 저장 뒤 `pending` 사건을 내고 `dispatcher.tryNext` 를 부른 다음 대기 줄을 다시 읽어 돌려준다. 그래서 응답의 줄은 이미 그 글이 빠진 줄일 수 있다.
- JSON 칸의 본보기: `PendingMessageStore` 의 `encode`/`decode`(버전 칸), `ContentDraftAssetsConverter`(`AttributeConverter`).
- 파일 길이 상한은 운영 Java 500줄이다. `ChatService.java` 499줄, `ChatEvent.java` 495줄이라 줄을 늘리지 않게 쓴다(`ChatEvent.user` 의 세로 null 나열을 한 줄로 줄이는 식).
- 마이그레이션 버전은 예약한 `V20261201234830__chat_message_sent_parts.sql` 을 쓴다. DDL 만 담는다.

## 의도 메모

- 글마다 행을 따로 저장하는 안과 받을 때 바로 행을 저장하는 안은 설계 DECISION1, DECISION3 에서 기각했다.
- 경계 칸이 깨졌거나 모르는 버전이면 칸이 없는 것으로 읽는다(설계 DECISION6). 대기 줄 칸처럼 예외로 올리지 않는다.
- `created_at` 은 저장한 시각 그대로 둔다(설계 DECISION5).

## 작업 항목

### 1. 마이그레이션 `backend/src/main/resources/db/migration/V20261201234830__chat_message_sent_parts.sql`

`ALTER TABLE chat_message ADD COLUMN sent_parts TEXT NULL COMMENT '...'`. 주석은 칸의 뜻을 한 줄로 쓰고 data-schema.md 를 가리킨다.

### 2. 값 타입 `SentParts` 와 변환기

- `backend/src/main/java/com/bifos/assistant/chat/conversation/domain/SentParts.java`: `record SentParts(List<Part> parts)`, `record Part(long pendingId, int length, Instant sentAt)`. `encode()` 는 `{"version":1,"parts":[...]}`, `static SentParts decode(String)` 는 null, 깨진 JSON, 모르는 버전, 빈 목록, 빠진 칸이면 null 을 돌려준다.
- `backend/src/main/java/com/bifos/assistant/chat/conversation/domain/SentPartsConverter.java`: `AttributeConverter<SentParts, String>`. `SentParts.decode` 를 쓴다.
- `ChatMessage` 에 `@Column(name = "sent_parts", updatable = false, columnDefinition = "TEXT") @Convert(converter = SentPartsConverter.class) @Getter private SentParts sentParts;` 와 `withSentParts(SentParts)` 를 더한다.

### 3. `PendingMessages.questionParts()`

말풍선이 없는 글(`!carried()`)마다 `Part(id, content.length(), createdAt)` 를 줄 순서로 낸다. 없으면 null.

### 4. `TurnIntent.Fresh` 와 저장

- `Fresh(List<Long> pendingIds, List<Long> carriedMessageIds, String questionText, SentParts parts)` 로 칸을 더하고 세 인자 생성자를 보조 생성자로 남겨 `parts` 를 null 로 넘긴다. 세 인자로 부르는 곳은 `ChatService.runPendingMessages` 하나이고 이것만 네 인자로 바꾼다.
- `ChatService.runPendingMessages` 가 같은 읽기의 `queue.questionParts()` 를 넘긴다.
- `ChatTurnRouting.saveQuestion` 이 새 질문 행에 `withSentParts(fresh.parts())` 를 적고, `ChatEvent.user(conversationId, messageId, text, parts)` 로 사건에 넣는다.

### 5. 사건과 이력

- `ChatEvent` 에 `List<SentParts.Part> parts` 칸(마지막)을 더하고 `user` 만 채운다. JSON 이 배열로 나가게 `SentParts` 가 아니라 목록을 둔다. 26개 인자 생성자를 보조 생성자로 남겨 `RoomNotices`, `DelegationActivityEvents` 를 고치지 않는다. `ChatEvent.user(id, messageId, text)` 세 인자 오버로드도 남겨 `SkillDelegationQuestions` 와 예약 작업 경로를 고치지 않는다.
- `ChatDtos.MessageView` 에 `List<SentParts.Part> parts` 를 더한다. `MessageHistoryViews.viewOf` 가 행의 `sentParts()` 를 옮긴다. 없으면 null. JSON 모양(배열, `sentAt` ISO 글)은 phase 3 의 브라우저 테스트가 실제 서버 응답으로 본다.

### 6. 대기 저장 응답의 `added`

- `PendingQueue` 에 선택 칸 `PendingMessage added` 를 더한다. `of(queue)` 는 null, `PendingMessageService.enqueue` 는 잠금 안에서 더한 글을 담아 돌려준다.
- `ChatDtos.PendingQueueView` 에 `@JsonInclude(NON_NULL) PendingMessageView added` 를 더한다. GET 과 풀기 응답에는 칸이 없다.

### 7. 테스트

- `backend/src/test/java/com/bifos/assistant/chat/SentPartsTest.java`(신규): 왕복, 깨진 JSON, 모르는 버전, 빈 목록이 null 이 된다.
- `PendingMessagesTest`: `questionParts()` 가 steer 글(`carried`)을 빼고 길이와 시각을 줄 순서로 내며, `length` 합과 `(글 수 - 1) * 2` 의 합이 `questionText().length()` 다. 이모지(UTF-16 두 단위) 글을 넣는다.
- `PendingMessageServiceTest.sendsTwoQueuedMessagesMergedAfterRunningTurnEnds`: 저장된 행의 `sentParts()` 가 두 글의 대기 번호와 길이, 받은 시각이고, `user` 사건의 `parts` 도 같으며, Hermes 가 받은 입력은 그대로다. `sendsImmediatelyWhenNoTurnIsRunning` 은 글 하나여도 경계 하나가 있다.
- `PendingMessageControllerTest`: `POST .../pending` 응답에 `added.id`, `added.text`, `added.createdAt` 이 있고, `GET .../pending` 응답에는 `added` 칸이 없다.
- `ChatRegenerateTest`: 경계가 있는 질문 행의 답을 다시 생성하면 같은 본문이 Hermes 에 가고 질문 행의 `sentParts` 가 그대로다.
- 이력 응답의 `parts` 는 `ChatRegenerateTest` 에서 `MessageHistoryViews.of` 로 확인한다.

### 8. 문서

- `docs/adr/ADR-048-응답-중에-보낸-메시지는-control-plane-이-쌓아-두고-다음-turn-으로-합쳐-보낸다.md`: 개정 줄과 "말풍선 경계 개정" 절을 더한다(설계의 "결정 기록 연결").
- `backend/docs/data-schema.md` 의 `chat_message`: `sent_parts` 의 뜻, 모양, 암호화 대상이 아닌 까닭.
- `docs/features/chat/chat/README.md` "응답 중 대기열": 합친 행에 경계를 남기는 것과 `added`.

## 검증

```bash
cd backend && java -version 2>&1 | head -1
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests '*SentPartsTest' --tests '*PendingMessagesTest' --tests '*PendingMessageServiceTest' --tests '*PendingMessageControllerTest' --tests '*ChatRegenerateTest' --tests '*JpaAuditingMigrationTest'
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew checkstyleMain checkstyleTest spotlessCheck archTest
node scripts/checks/check-file-length.mjs
node scripts/checks/check-migration-versions.mjs
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/resources/db/migration/V20261201234830__chat_message_sent_parts.sql` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/conversation/domain/SentParts.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/conversation/domain/SentPartsConverter.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/conversation/domain/ChatMessage.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/conversation/domain/PendingMessages.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/dto/TurnIntent.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/dto/ChatEvent.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/dto/PendingQueue.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/ChatService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/ChatTurnRouting.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/presentation/ChatDtos.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/presentation/MessageHistoryViews.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/nextturn/application/PendingMessageService.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/SentPartsTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/chat/PendingMessagesTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/PendingMessageServiceTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/presentation/PendingMessageControllerTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/ChatRegenerateTest.java` | 수정 |
| `docs/adr/ADR-048-응답-중에-보낸-메시지는-control-plane-이-쌓아-두고-다음-turn-으로-합쳐-보낸다.md` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
| `docs/features/chat/chat/README.md` | 수정 |
