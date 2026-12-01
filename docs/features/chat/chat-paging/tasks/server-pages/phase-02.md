# Phase 02. 새 조회와 이번 줄로 좁힌 부가 정보, 기억 사용의 실행 번호 인자

**Execution profile**: standard

## 목표

`GET /api/v1/chat/conversations/{id}/messages/page` 를 열고, 응답 조립을 `MessageHistoryViews` 로 옮겨 옛 조회와 함께 쓴다. 부가 정보는 이번 줄로만 묻는다. 기억 사용 조회에 `executionIds` 를 더한다.

**범위 외**: 웹(다음 PR).

## 컨텍스트

**요구사항**: REQ1, REQ2, REQ5, REQ7, REQ9

**근거 문서**: `docs/features/chat/chat-paging/design.md` 의 「인터페이스와 데이터」, 「책임과 경계」

- 인자는 많아야 하나다. 둘 이상이면 `VALIDATION_FAILED`. 대화 주인 확인(`CONVERSATION_NOT_FOUND`)이 커서 확인보다 먼저다.
- 응답 안에 없는 답장 원문은 `MessagePages.byIds` 로 읽어 상자만 만들고 `messages` 에 넣지 않는다.
- `deliveryStates(대화)`, `AutoTurnNoticeStatuses.byNotice(대화)` 는 다른 호출자가 있어 남긴다.

## 작업 항목

### 1. 줄로 좁힌 부가 정보

`AgentExecutionRepository`(500줄)와 `ChatService`(497줄)는 상한에 닿아 있다. 맡김 실행 조회는 기존 대화 단위 메서드를 줄로 좁힌 질의로 바꿔 끼우고(다른 호출자 `MentionLines.requireRegenerable` 도 그 답과 질문 번호로 부른다), 같은 파일의 여러 줄 주석을 한 줄로 줄여 상한을 지킨다. `ChatService` 는 새 import 를 `List` 로 맞춰 두 줄 안에서 끝낸다.

- `backend/src/main/java/com/bifos/assistant/chat/attachment/application/AttachmentService.java`, `backend/src/main/java/com/bifos/assistant/chat/attachment/infra/ChatAttachmentRepository.java`: 메시지 번호 목록으로 읽는 조회.
- `backend/src/main/java/com/bifos/assistant/chat/delivery/application/ResultDeliveryRecorder.java`, `backend/src/main/java/com/bifos/assistant/chat/delivery/infra/ResultDeliveryRepository.java`: 알림 줄 번호 목록으로 묻는 `statesByNotice`, `delegationResultsByNotice` 변형.
- `backend/src/main/java/com/bifos/assistant/chat/delivery/application/AutoTurnNoticeStatuses.java`, `backend/src/main/java/com/bifos/assistant/chat/delivery/application/port/AutoTurnNoticeLabels.java`, `backend/src/main/java/com/bifos/assistant/orchestration/application/NativeDelegationNoticeLabels.java`, `backend/src/main/java/com/bifos/assistant/orchestration/infra/HermesSessionBindingRepository.java`: 알림 줄 번호 목록 변형.
- `backend/src/main/java/com/bifos/assistant/usage/execution/infra/AgentExecutionRepository.java`, `backend/src/main/java/com/bifos/assistant/chat/turn/application/MentionLines.java`: 실행 번호나 질문 번호로 좁힌 맡김 실행.
- `backend/src/main/java/com/bifos/assistant/chat/turn/application/DelegationLines.java`, `backend/src/main/java/com/bifos/assistant/chat/turn/application/ChatConversationQueries.java`, `backend/src/main/java/com/bifos/assistant/chat/turn/application/ChatService.java`: `attachmentsByMessage`, `deliveredResults`, `mentionMarks` 가 줄 목록을 받는다.

### 2. `backend/src/main/java/com/bifos/assistant/chat/turn/presentation/MessageHistoryViews.java`, `ChatController.java`, `ChatDtos.java`

조립을 옮기고 `MessagePageView(messages, hasOlder, hasNewer)` 를 더한다. 컨트롤러는 `page` 입구를 더한다. ChatController 를 직접 만드는 테스트의 생성자 인자를 맞춘다.

### 3. `backend/src/main/java/com/bifos/assistant/chat/conversation/application/MemoryUseService.java`, `backend/src/main/java/com/bifos/assistant/chat/turn/presentation/MemoryUseController.java`

`executionIds`(쉼표, 최대 100개)를 받아 그 대화 답 줄의 실행만 남긴다. 101개 이상이면 `VALIDATION_FAILED`.

### 4. 테스트 `backend/src/test/java/com/bifos/assistant/chat/paging/MessagePageApiTest.java`, `backend/src/test/java/com/bifos/assistant/chat/MemoryUseServiceTest.java`

새 조회의 응답 형식, 경계 묶음, 버전 사슬, 범위 밖 답장 원문 상자, 404 와 400, 범위 밖 첨부가 응답에 없음. 기억 사용은 다른 대화 실행을 뺀다.

### 5. 문서

`docs/features/chat/chat/README.md` 의 내부 값 표에 새 조회를 더하고, `docs/features/chat/chat-paging/README.md` 의 지금 동작과 상태를 맞춘다. 스펙 REQ1 의 「정확히 30개」 를 예약 묶음의 시작 알림 줄 경우와 맞춘다.

## 검증

```bash
cd backend && ./gradlew test --tests '*MessagePageApiTest' --tests '*MemoryUseServiceTest' --tests '*MessagePagesTest' --tests 'com.bifos.assistant.chat.*' --tests '*NativeDelegation*' --tests '*ConversationTaskLabelTest'
cd backend && ./gradlew qualityCheck
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/chat/attachment/application/AttachmentService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/attachment/infra/ChatAttachmentRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/delivery/application/ResultDeliveryRecorder.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/delivery/infra/ResultDeliveryRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/delivery/application/AutoTurnNoticeStatuses.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/delivery/application/port/AutoTurnNoticeLabels.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/NativeDelegationNoticeLabels.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/infra/HermesSessionBindingRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/infra/AgentExecutionRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/MentionLines.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/DelegationLines.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/ChatConversationQueries.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/ChatService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/presentation/MessageHistoryViews.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/presentation/ChatController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/presentation/ChatDtos.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/conversation/application/MessagePages.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/conversation/application/MemoryUseService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/presentation/MemoryUseController.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/paging/MessagePageApiTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/chat/MemoryUseServiceTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/**/*.java` | 신규·수정 |
| `docs/features/chat/chat/README.md` | 수정 |
| `docs/features/chat/chat-paging/README.md` | 수정 |
| `docs/features/chat/chat-paging/spec.md` | 수정 |
| `docs/features/README.md` | 수정 |
| `docs/features/chat/README.md` | 수정 |
