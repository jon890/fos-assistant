# Phase 01. 서버가 사람이 쓰는 대화를 기본 대화 하나로 좁힌다

**Execution profile**: standard

## 목표

사람이 보낼 수 있는 대화를 기본 대화 하나로 좁히고, 대화 없이 온 요청을 기본 대화로 돌린다.

**범위 외**: 화면과 사용 사례 API(PR1b2, `index.json` 의 deferred).

## 컨텍스트

**요구사항**: REQ1(서버), REQ2(서버)

**근거 문서**: `docs/features/single-chat-ui/spec.md`, `docs/features/single-chat-ui/design.md` 의 「대화를 하나로」, 「보관함 대화의 대기 줄」

- 이어 쓰기 판정은 `chat/conversation/application/ConversationEntry.writableFor` 하나다. 보내기(`ChatTurnRouting.requireWritable`), 대기 메시지(`PendingMessageController`), 스킬 맡기기(`SkillDelegations`, `SkillDelegationQuestions`), 대화방 응답(`RoomController`), 목록(`ChatController.conversations`)이 모두 이것을 부른다.
- 기본 대화 찾기와 만들기는 `chat/room/application/RoomConversations.findOrCreate` 다. 하위 기능 순서(`SubFeatureOrder`)에서 `room` 이 `turn`, `nextturn` 아래라 두 곳에서 부를 수 있다. `chat.conversation` 은 `room` 아래라 부르지 못한다.
- 평가 전용 사용자는 `AppUser.evaluation` 이다. `user` 는 `chat` 보다 아래층이다.

## 의도 메모

- 판정 기준은 목적(`ROOM`)뿐이다(design DECISION32). 에이전트가 기본 비서인지 보지 않는다.
- `ChatConversationManagement.startEmpty` 는 평가(`QuestionConversations`, `DeployCheckRunner`)가 쓰므로 남긴다. HTTP 의 빈 대화 만들기와 스킬 맡기기만 기본 대화로 돌린다.
- 스킬 맡기기의 질문이 기본 대화에 남으므로 새로 만든 대화 표시(`SkillDelegationQuestion.createdConversation`)를 없앤다. 남겨 두면 실패 정리가 기본 대화를 지운다.
- 보내기의 사용자 한도 거절 뒤 빈 대화 지우기(`ChatTurnRouting.openTurn`)는 새로 만든 대화에만 걸린다. 사람의 보내기는 늘 기본 대화 번호를 `route` 에 넘기므로 기본 대화를 지우지 않는다.
- 요청의 에이전트 코드는 기본 대화에 이어 쓸 때처럼 읽지 않는다. 대화 없이 온 첨부와 답장은 지금처럼 `VALIDATION_FAILED` 다.
- 보관함 대화의 대기 줄은 멈추고(`holdIfAnyLeft`), 그 대화의 자동 turn(위임 결과)은 막지 않는다.

## 작업 항목

### 1. `ConversationEntry`

- `writableFor(user)`: `purpose == ROOM` 이면 참. 평가 전용 사용자(`AppUserRepository` 로 한 번 읽음)는 에이전트가 기본 비서인 `CHAT` 도 참. 점검 대화 예외를 지운다. Javadoc 을 새 규칙으로 고친다.

### 2. `ChatTurnRouting.route`, `routeSend`

- 대화 번호 없이 온 사람의 보내기(`routeSend`)는 `RoomConversations.findOrCreate(user)` 의 대화로 이어 쓴다. 기본 비서가 없으면 `AGENT_NOT_FOUND` 그대로다. 첨부·답장의 「대화가 있어야 한다」 검사는 그대로 둔다.
- 자동 turn 이 부르는 `route` 는 바꾸지 않는다.

### 3. `ChatController.start`(`POST /api/v1/chat/conversations`)

- `ChatService` 에 기본 대화를 여는 메서드(`openRoom`)를 두고, 컨트롤러는 그 대화의 공개 번호를 돌려준다.

### 4. `ChatConversationManagement.rename`

- 모든 대화를 `VALIDATION_FAILED` 로 거절한다. 지우기는 그대로(대화방만 거절).

### 5. `SkillDelegationQuestions.ask`

- 대화 번호가 없으면 `RoomConversations.findOrCreate` 의 대화. `created` 는 거짓.

### 6. `NextTurnDispatcher.tryPending`

- 주인을 읽은 뒤 `ConversationEntry.writable` 이 거짓이면 `holdUnsent` 하고 거짓을 돌려 위임 결과 깨우기로 넘어간다.

### 7. 테스트 준비 옮기기

- 「대화 없이 보내면 새 보통 대화가 생긴다」 를 전제로 한 Control Plane 테스트를 기본 대화(`chat.openRoom`, 같은 사용자의 대화가 여럿 필요하면 `Conversation.startedForRoom` 줄)로 옮긴다. 지우기처럼 보관함 대화가 필요한 흐름은 평가 전용 사용자의 보통 대화나 저장소로 만든 지난 대화를 쓴다.
- 테스트 지원 API(`ChatTestSupportController`): 다른 에이전트와의 대화는 기본 대화로 만들고, `DELETE /api/v1/test-support/chat/room` 으로 부르는 사람의 기본 대화를 지운다. 브라우저 공통 fixture(`web/test/browser/fixtures.ts`)가 검사마다 부른다. 브라우저 검사는 사용자 하나를 함께 쓰기 때문이다.

### 8. 이 phase 를 검증하는 `ReadOnlyConversationTest`, `ConversationEntryTest`

- `ConversationPublicIdTest`(MockMvc HTTP): 대화 없이 보낸 글과 빈 대화 만들기가 기본 대화 번호를 주고 새 대화가 없다. `ConversationEntryTest`: 에이전트 코드와 상관없이 기본 대화 하나. 기본 비서의 `CHAT` 과 점검 대화의 보내기, 대기 메시지가 `VALIDATION_FAILED`. 평가 사용자의 `CHAT` 은 보낼 수 있다. 이름 바꾸기 거절. `SkillDelegationTest`: 스킬 맡기기를 대화 없이 보내면 기본 대화에 질문이 남는다. `UserExecutionLimitChatTest`: 한도 거절 뒤에도 기본 대화가 남는다.
- 대기 줄 멈춤: 보관함 대화의 대기 줄이 보내지지 않고 멈춘다.

## 검증

```bash
cd backend && ./gradlew test --tests '*ReadOnlyConversationTest' --tests '*ConversationEntryTest' --tests '*ChatController*' --tests '*SkillDelegation*' --tests '*NextTurnDispatcher*'
cd backend && ./gradlew checkstyleMain checkstyleTest spotlessCheck
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/chat/conversation/application/ConversationEntry.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/ChatTurnRouting.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/ChatService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/ChatConversationManagement.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/presentation/ChatController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/nextturn/application/SkillDelegationQuestions.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/nextturn/application/NextTurnDispatcher.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/ReadOnlyConversationTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/ConversationEntryTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/testsupport/ChatTestSupportController.java` | 수정 |
| `web/test/browser/fixtures.ts` | 수정 |
| `web/test/browser/helpers.ts` | 수정 |
