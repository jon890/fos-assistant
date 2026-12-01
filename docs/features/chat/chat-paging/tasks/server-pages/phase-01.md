# Phase 01. 단위 30개와 경계 묶음의 시작 줄을 고르는 MessagePages

**Execution profile**: standard

## 목표

대화의 메시지를 커서(최근, before, after, around, aroundExecution)로 30개 단위씩 고르는 빈을 만들고 `ChatService.history` 가 커서를 받게 한다.

**범위 외**: HTTP 조회, 부가 정보 좁히기, 기억 사용(phase 02).

## 컨텍스트

**요구사항**: REQ1, REQ2, REQ5, REQ9

**근거 문서**: `docs/features/chat/chat-paging/spec.md`, `docs/features/chat/chat-paging/design.md`

- 단위는 같은 대화의 다른 줄이 `replaces_message_id` 로 가리키지 않는 줄이다. 버전 사슬의 앞 버전은 단위가 아니고 같은 응답에 담는다(설계 DECISION3).
- 시작 줄은 steer 가 아닌 USER 줄이나 `RoomLines.interjected` 가 아닌 SYSTEM 줄이다. 시작 줄이 USER 이고 바로 앞 단위가 끼어들지 않은 SYSTEM 이면 그 줄도 담는다(예약 묶음).
- `ChatService` 는 500줄 상한 가까이 있어 새 메서드를 더하지 않고 `history` 의 인자를 바꾼다(설계 DECISION9).

## 작업 항목

### 1. `backend/src/main/java/com/bifos/assistant/chat/conversation/infra/ChatMessageRepository.java`

`findUnitsBefore(conversationId, before, Pageable)`(번호 내림차순), `findUnitsAfter(conversationId, after, Pageable)`(오름차순), `findByConversationIdAndIdIn`, `findByConversationIdAndReplacesMessageId`, `findFirstByConversationIdAndExecutionIdAndRoleOrderByIdDesc` 를 더한다. 단위 질의는 `not exists (select r from ChatMessage r where r.replacesMessageId = m.id)` 로 쓴다. `RepositoryQueryMysqlTest` 가 자동으로 MySQL 에서 돌린다.

### 2. `backend/src/main/java/com/bifos/assistant/chat/conversation/application/dto/MessageCursor.java`, `MessageSlice.java`

커서 record(종류와 번호, `ALL` 과 `LATEST` 상수)와 결과 record(`messages`, `hasOlder`, `hasNewer`).

### 3. `backend/src/main/java/com/bifos/assistant/chat/conversation/application/MessagePages.java`

`read(conversationId, cursor)` 와 `byIds(conversationId, ids)`. 커서 번호가 그 대화의 메시지가 아니면 `MESSAGE_NOT_FOUND`. `around` 는 앞 버전이면 사슬의 마지막 버전을 단위로 쓰고, 앞 15개와 그 단위를 포함한 뒤 15개를 고른다. 앞쪽으로 읽은 결과는 시작 줄까지 더 읽는다. 앞 버전을 단계마다 한 번에 읽어 담고 번호 오름차순으로 낸다.

### 4. `backend/src/main/java/com/bifos/assistant/chat/turn/application/ChatConversationQueries.java`, `ChatService.java` 와 호출부

`history(user, conversationId, cursor)` 가 `MessageSlice` 를 낸다. 보고 열람 표시는 `ALL`, `LATEST` 에서만 한다. 호출부 `ChatController.messages`, `backend/src/main/java/com/bifos/assistant/quality/application/EvalService.java`, `backend/src/main/java/com/bifos/assistant/quality/application/DeployCheckObserver.java` 와 테스트는 `MessageCursor.ALL` 로 부른다.

### 5. `backend/src/test/java/com/bifos/assistant/chat/MessagePagesTest.java`

알림 줄이 섞인 40줄의 최근 30개, before 반복의 중복 없음, after, around(앞 버전 커서 포함), aroundExecution, 경계가 답에 걸린 경우, 조용한 예약 묶음의 지시와 답에서 시작 알림 줄, 버전 사슬, 다른 대화 커서의 `MESSAGE_NOT_FOUND`.

## 검증

```bash
cd backend && ./gradlew test --tests '*MessagePagesTest' --tests '*ChatServiceTest' --tests '*EvalServiceTest' --tests '*DeployCheck*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/chat/conversation/infra/ChatMessageRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/conversation/application/dto/MessageCursor.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/conversation/application/dto/MessageSlice.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/conversation/application/MessagePages.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/ChatConversationQueries.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/ChatService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/presentation/ChatController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/quality/application/EvalService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/quality/application/DeployCheckObserver.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/MessagePagesTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/*/*.java` | 신규·수정 |
