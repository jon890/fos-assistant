# Phase 02. 옮긴 줄과 알림 줄을 기본 대화에 남긴다

**Execution profile**: standard

## 목표

보관함 대화(점검 대화와 지난 대화)에 사람이 없는 turn 의 답이 남거나 새 알림이 생기면, 기본 대화에도 줄 하나를 남겨 사람이 기본 대화만 보고 알게 한다.

**범위 외**: 웹이 그 줄을 그리는 모양(phase 04), 기억 판정의 조건 4(phase 03).

## 컨텍스트

**요구사항**: REQ4, REQ13

**근거 문서**: `docs/features/single-chat-ui/design.md` 의 「사람이 없을 때 생긴 결과의 자리」, 「할 일과 알림의 새 자리」, 「실패와 일관성」

- 알림 줄을 쓰는 지금 길은 `chat/turn/application/ConversationNotices.java` 다. turn 잠금 없이 `SYSTEM` 메시지를 저장하고 `ConversationEventHub` 로 알린다.
- 살펴보기는 `proactive/check/application/ProactiveCheckService.finish` 가 turn 이 돌아온 뒤 정리한다. 답은 `ChatTurnLifecycle.finishCheck` 가 `CheckTurn.answer` 의 `CheckAnswer(text, notice, omit)` 로 저장한다.
- 보관함 대화의 자동 turn 은 `chat/nextturn/application/DelegationWakeService.runAutoTurn` → `ChatService.runDelegationResults` → `ChatDeliveryTurns.runDelegationResults` 다. 지금은 결과를 돌려주지 않는다.
- 알림 저장은 `NotificationService` 가 하고 커밋 뒤 `NotificationCreated(notificationId, userId, kind, ...)` 사건을 낸다. 갈 곳은 사건에 없어 알림 줄을 다시 읽는다.
- 메시지 본문은 암호화될 수 있어(`chat_message.content_key_id`) SQL 로 본문 머리를 찾지 않는다. 메시지를 읽은 뒤 Java 에서 본다.
- 하위 기능 순서(`SubFeatureOrder`)에서 `chat.room` 은 `chat.turn` 아래다. 화면에 알리는 `ConversationEventHub` 가 `chat.turn` 에 있고 `chat.turn.application` 은 클래스 수 상한(25)에 닿아 새 `RoomNotices` 는 `chat.nextturn.application` 에 둔다. 설계의 「책임과 경계」 를 같이 고친다.

## 의도 메모

- 옮긴 줄과 알림 줄은 Hermes session 에 들어가지 않는다. 지금 알림 줄과 같다.
- 쓰다 실패하면 로그만 남긴다. 원본 답과 알림은 그대로다.
- 마이그레이션 버전은 `V20261105074449` 로 예약했다.

## 작업 항목

### 1. `chat_message.notification_id`

- `backend/src/main/resources/db/migration/V20261105074449__chat_message_notification_id.sql`: `chat_message` 에 `notification_id BIGINT NULL` 을 더한다. 외래 키는 두지 않는다. 컬럼 주석 파일이 있으면 같이 고친다.
- `ChatMessage` 에 `notificationId` 칸과 `fromNotification(conversationId, content, notificationId, now)` 를 더한다.

### 2. 끼어든 줄의 판정

- `chat/conversation/domain/RoomLines.java`(새): 옮긴 줄의 머리 `[옮긴 결과]` 와 `interjected(ChatMessage)`(알림 줄이거나 옮긴 줄). `ChatService.regenerate` 와 `ChatTurnRouting.previousQuestion` 이 이 줄을 건너뛴다.
- `ReplyTargets.resolve` 가 옮긴 줄을 답장으로 집게 한다. `ReplyInput` 이 그 글을 입력에 넣는지 확인한다.

### 3. `RoomNotices`(새, `chat.nextturn.application`)

- `transfer(userId, firstLine, body)`: 기본 대화를 찾고 없으면 만든 뒤 `[옮긴 결과] <첫 줄>\n\n<답>` 을 `SYSTEM` 으로 저장하고 알린다. 새 트랜잭션이다.
- 알림 사건 `NotificationCreated` 를 커밋 뒤에 듣는다. 설계 「할 일과 알림의 새 자리」 의 종류 표대로 줄을 적거나 적지 않고, 적으면 제목과 본문을 `notification_id` 와 함께 남긴다.
- `NotificationService` 에 번호로 알림을 읽는 공개 메서드를 더한다.

### 4. 부르는 곳

- `ProactiveCheckRun` 이 `answer` 로 낸 `ASSISTANT` 답 글을 들고, `ProactiveCheckService.finish` 가 돌아온 turn 에서 계기별 첫 줄로 `transfer` 를 부른다.
- `ChatDeliveryTurns.runDelegationResults` 와 `ChatService.runDelegationResults` 가 끝난 `ChatTurn` 을 돌려주고, `DelegationWakeService` 가 기본 대화가 아닌 대화에서 멈추지 않은 답이면 「「<대화 제목>」 에 결과가 왔어요」 로 `transfer` 를 부른다.

### 5. 메시지 응답

- `ChatDtos.MessageView` 에 `NoticeLink notice`(알림 종류, 갈 곳 종류, 갈 곳 번호)를 더하고 `ChatController.messages` 가 `notification_id` 가 있는 줄에 채운다.

### 6. 문서

- `docs/features/proactive.md` 의 「대화에 남는 것」 과 점검 대화, `docs/features/agent-team.md` 의 「대화방」, `backend/docs/data-schema.md` 의 `chat_message`, 설계의 「책임과 경계」 의 `chat.room` 행.

### 7. 테스트

- `backend/src/test/java/com/bifos/assistant/chat/RoomNoticesTest.java`(새): 살펴보기 답이 옮긴 줄을 한 번 남김, 무소식은 남기지 않음, 보관함 자동 답이 옮긴 줄을 남김, 기본 대화의 자동 답은 남기지 않음, 알림 종류마다 줄을 적거나 적지 않음과 응답의 갈 곳, 옮긴 줄과 알림 줄이 답 뒤에 있어도 다시 생성이 됨, 옮긴 줄을 답장으로 집을 수 있음.

## 검증

```bash
java -version
cd backend && ./gradlew test --tests 'com.bifos.assistant.chat.RoomNoticesTest' --tests 'com.bifos.assistant.chat.DelegationWakeServiceTest' --tests 'com.bifos.assistant.proactive.ProactiveCheckTurnTest' --tests 'com.bifos.assistant.chat.ChatReplyTurnTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/docs/data-schema.md` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/conversation/domain/ChatMessage.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/conversation/domain/RoomLines.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/nextturn/application/DelegationWakeService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/reply/application/ReplyInput.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/reply/application/ReplyTargets.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/ChatDeliveryTurns.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/ChatService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/ChatTurnRouting.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/nextturn/application/RoomNotices.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/presentation/ChatController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/presentation/ChatDtos.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/notification/application/NotificationService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/CheckTransferLines.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckRun.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckService.java` | 수정 |
| `backend/src/main/resources/db/migration/V20261105074449__chat_message_notification_id.sql` | 신규 |
| `backend/src/test/java/com/bifos/assistant/chat/ChatAttachmentTurnTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/ChatReplyTurnTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/ConversationEventControllerTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/ConversationMissingAgentTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/ConversationPagingTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/ConversationPublicIdTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/DelegationWakeServiceTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/ModelTierRequestValidationTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/NativeResultHistoryTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/ReadOnlyConversationTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/RoomNoticesTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/chat/SourceReadMessagesTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/ToolDetailStreamTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/UserExecutionLimitChatTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/proactive/ProactiveCheckTurnTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/task/ConversationTaskLabelTest.java` | 수정 |
| `docs/features/agent-team.md` | 수정 |
| `docs/features/chat-reference.md` | 수정 |
| `docs/features/proactive.md` | 수정 |
| `docs/features/single-chat-ui/design.md` | 수정 |
