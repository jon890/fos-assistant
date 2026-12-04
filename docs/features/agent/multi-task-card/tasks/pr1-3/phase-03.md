# Phase 03. 위임 결과의 "결과가 도착했어요" 알림 줄을 없애고 다시 전달 자리를 결과 답으로 옮긴다

**Execution profile**: standard

## 목표

`agent_delegate` 로 맡긴 위임(지금은 사람의 turn, 예약 작업 turn, 먼저 살펴보기의 위임 모두)의 결과를 전하는 자동 turn 이 "… 에이전트의 결과가 도착했어요" 알림 줄과 결과 도착 줄을 만들지 않는다.
그 묶음의 상태와 다시 전달은 알림 줄 대신 결과 답 메시지에, 실행 없이 실패한 묶음은 카드 응답의 새 칸에 들어간다.

**범위 외**: 웹이 새 자리에 단추를 그리는 것은 phase 4. 일 묶음의 다시 전달은 카드가 갖는다(phase 2). Hermes 내장 위임(`NATIVE_DELEGATION`)과 승인 결과(`CONNECTOR_ACTION`)의 알림 줄은 지금 그대로다(설계 "일 하나의 결과 답" 끝 문단). 이미 저장된 알림 줄과 그 아래 단추는 그대로 보인다.

## 컨텍스트

**요구사항**: REQ6

**근거 문서**: `docs/features/agent/multi-task-card/spec.md`(DECISION24, DECISION17), `docs/features/agent/multi-task-card/design.md` 의 "일 하나의 결과 답" 마지막 문단과 결정 DECISION16

- 위임 결과 알림 줄은 `ChatDeliveryTurns.runDelegationResults` 가 `ChatDeliveryInput.delegationNotice` 로 만들고, `recordDelivery` 가 그 줄 번호를 묶음의 `delegation_notice_message_id` 와 결과 도착 줄 사건(`resultLines`)에 쓴다.
- 이력 API(`chat/turn/presentation/MessageHistoryViews.java` 의 `deliveryOf`)는 `SYSTEM` 줄에만 묶음 상태를 붙인다(`ResultDeliveryRecorder.statesByNotice`). 알림 줄이 없어지면 다시 전달 단추가 갈 곳이 없다.
- 묶음 상태를 알림 줄로 찾는 곳이 둘 더 있다. `quality/application/DeployCheckObserver.java` 의 `delegationSettled`, `delegationDelivered`(`chat.deliveryStates`, `delegationResultsByNotice`)와 `connector/handoff/application/DelegatedTaskCards.java` 의 `noticeOf`(카드의 "결과 보기").
- 결과 답의 실행 번호는 묶음의 `last_attempt_execution_id` 이고 `ResultDeliveryRecorder.delegationTurns` 가 위임 실행 번호마다 그것을 준다.

## 의도 메모

- 알림 줄을 두고 글만 바꾸는 안은 스펙 DECISION24 가 고르지 않았다.
- 단추 자리는 하나다. 묶음의 마지막 알림 줄이 있으면 그 줄(옛 묶음과 다시 전달이 남긴 "다시 전달" 줄), 없고 마지막 시도 실행의 결과 답 메시지가 있으면 그 답, 둘 다 없으면 대화 끝이다. 결과 답 turn 이 실패하면 답 메시지가 저장되지 않으므로(`chat/turn/application/ChatTurnLifecycle.java`) 가장 흔한 실패는 대화 끝으로 간다. 일 묶음(`work_id` 있음)은 세 자리 모두에서 빼고 카드가 갖는다.
- 대화 끝의 묶음 이력 API 는 나눠 받으므로 대화 끝을 모른다. 그래서 대화마다 한 번 읽는 카드 응답(`TaskCardsView`)에 넣는다.
- 다시 전달이 남기는 "다시 전달" 알림 줄(`ChatService.RETRY_NOTICE`)은 사람이 누른 동작의 기록이라 그대로 둔다.

## 작업 항목

### 1. 위임 결과 알림 줄을 만들지 않는다

- `ChatDeliveryTurns.runDelegationResults` 가 위임 결과의 알림 줄을 더하지 않는다. `recordDelivery` 는 `delegationNoticeMessageId` 를 null 로 넘기고 결과 도착 줄 사건(`resultLines`)을 내지 않는다. 쓰지 않게 된 `resultLines` 와 `ChatDeliveryInput.delegationNotice` 를 지운다.
- 이 변경을 단언하는 기존 테스트를 고친다. 위임 결과가 자동 turn 으로 갔다는 확인은 알림 줄 대신 묶음(`result_delivery`)과 결과 답 메시지로 한다.

### 2. 묶음 상태를 결과 답과 대화로 읽는다

phase 1 의 새 `chat/delivery/application/ResultDeliveryReads.java` 에 더한다(`ResultDeliveryRecorder` 는 385줄이라 읽기를 늘리지 않는다).

- `statesByExecution(conversationId, executionIds)`: 마지막 시도의 실행 번호마다 묶음 번호와 상태.
- `unattachedRetryable(conversationId)`: 알림 줄이 없고 마지막 시도 실행의 `ASSISTANT` 메시지도 없는 `FAILED`, `STOPPED` 묶음. 일 묶음은 뺀다. 답 메시지가 있는지는 `ChatMessageRepository` 에서 그 실행 번호들로 한 번에 읽는다.
- `states(conversationId)`: 알림 줄과 상관없이 그 대화의 모든 묶음 상태. `delegationResults(conversationId)`: 모든 묶음의 위임 항목 실행 번호.
- `ResultDeliveryRepository` 에 필요한 질의(`findByConversationIdAndLastAttemptExecutionIdIn` 등)를 더한다.

### 3. 이력 API 가 결과 답에 묶음 상태를 붙인다

`chat/turn/presentation/MessageHistoryViews.java`: `ASSISTANT` 메시지는 알림 줄이 없는 묶음만 그 실행 번호로 `statesByExecution` 을 읽어 같은 `DeliveryView` 칸(`delivery`)에 넣는다. `SYSTEM` 줄은 지금처럼 알림 줄로 읽되 일 묶음은 넣지 않는다. 일 묶음을 다시 전달하면 "다시 전달" 알림 줄이 마지막 알림 줄 칸에 들어가는데(`ChatDeliveryTurns.recordRetry`, `claimRetry`), 그 줄에 단추를 두면 카드와 두 곳에 생긴다.

### 4. 카드 응답에 대화 끝의 실패 묶음을 넣는다

- `connector/handoff/application/dto/TaskCardsView.java` 에 `List<DeliveryRef> failedDeliveries` 칸을 더한다(`DeliveryRef` 는 phase 2 가 만들었다).
- `DelegatedTaskCards.cards` 가 `unattachedRetryable` 로 채운다. `withElsewhere` 와 `TaskCardsView` 를 만드는 곳(`grep -rn "new TaskCardsView"`)을 함께 고친다.

### 5. 알림 줄로 찾던 두 곳을 묶음으로 찾게 한다

- `quality/application/DeployCheckObserver.java`: `chat.deliveryStates` 대신 그 대화의 모든 묶음 상태, `delegationResultsByNotice` 대신 `delegationResults`. `chat/turn/application/ChatService.deliveryStates` 와 `ChatDeliveryTurns.deliveryStates` 는 쓰는 곳이 없어지면 지운다.
- `DelegatedTaskCards.noticeOf` 를 지우고 끝난 맡긴 카드의 "결과 보기" 는 `delegationTurns` 의 결과 답 실행(없으면 맡긴 답)으로 간다. 옛 알림 줄이 있는 결과는 지금처럼 `resultMessageId` 로 간다.

### 6. 테스트

- 새 `backend/src/test/java/com/bifos/assistant/chat/DelegationResultNoticeTest.java`: 예약 작업 turn 의 위임과 사람 turn 의 위임 결과를 전하는 자동 turn 뒤 대화에 `SYSTEM` 줄이 없고, 묶음의 `last_attempt_notice_message_id` 와 `delegation_notice_message_id` 가 비며, 이력 API 의 결과 답 메시지 `delivery` 에 묶음 번호와 상태가 있다. 가짜 Hermes 가 결과 답 turn 을 실패시키면 답 메시지가 없고 그 묶음이 카드 응답 `failedDeliveries` 에 들며 다시 전달 API 로 다시 받는다. 다시 전달 뒤에는 "다시 전달" 알림 줄에 상태가 붙고 `failedDeliveries` 에서 빠진다. 결과 답 turn 을 중지해 글이 남으면 그 답 메시지의 `delivery.status` 가 `STOPPED` 다. 일 묶음은 어느 자리에도 들지 않는다. Hermes 내장 위임 결과의 알림 줄은 그대로 있다.
- 알림 줄을 단언하던 기존 테스트를 고친다(변경 파일 표의 테스트).

### 7. 문서

- `docs/features/agent/agent-team/spec.md` REQ4, DECISION33 과 `docs/features/agent/agent-team/README.md` 의 결과 도착 줄: 개정 줄로 큰 작업 카드 스펙을 가리키고, 위임 결과에는 결과 도착 줄과 알림 줄이 없다고 적는다. 예약 작업과 먼저 살펴보기의 위임도 같다.
- `docs/features/chat/assistant-hub/spec.md` REQ2, REQ10, DECISION26: 결과 도착 줄 없이 결과 답으로 온다는 개정 줄. `/` 스킬 맡기기가 일이 되는 부분은 PR1-4 가 적는다.
- `docs/features/agent/agent-skill/README.md` 의 "결과 전달이 끝나지 않았을 때": 다시 전달 단추가 결과 답 아래와 카드에 있다.

## 검증

```bash
cd backend && ./gradlew test --tests 'com.bifos.assistant.chat.*' --tests 'com.bifos.assistant.quality.application.DeployCheckObserverDelegationTest' --tests 'com.bifos.assistant.connector.handoff.*' --tests 'com.bifos.assistant.proactive.*' --tests 'com.bifos.assistant.task.TaskAgentRequestsTest' --tests 'com.bifos.assistant.mcp.McpMemoryForgetToolTest' --tests 'com.bifos.assistant.orchestration.*'
cd backend && ./gradlew archTest checkstyleMain checkstyleTest
node --test test/repo/doc-files.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/ChatDeliveryTurns.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/ChatDeliveryInput.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/ChatService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/delivery/application/ResultDeliveryReads.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/delivery/infra/ResultDeliveryRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/presentation/MessageHistoryViews.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/dto/TaskCardsView.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/DelegatedTaskCards.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/quality/application/DeployCheckObserver.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/DelegationResultNoticeTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/chat/DelegationWakeServiceTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/ResultDeliveryRetryTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/DelegationLinesTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/FirstResponseLatencyTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/RecoveredRunRecorderTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/PendingBeforeDelegationTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/paging/MessagePageApiTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/McpMemoryForgetToolTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/task/TaskAgentRequestsTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/handoff/DelegatedTaskStopTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/handoff/DelegatedTaskCardsTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/proactive/ProactiveCheckRecoveryTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/proactive/ProactiveCheckEndTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/quality/application/DeployCheckObserverDelegationTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/ResultDeliveryRecordTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/DelegationWakeUserLimitTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/ResultDeliveryRetryUserLimitTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/orchestration/SkillDelegationTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/recovery/application/RestartReconcilerTest.java` | 수정 |
| `docs/features/agent/agent-team/spec.md` | 수정 |
| `docs/features/agent/agent-team/README.md` | 수정 |
| `docs/features/chat/assistant-hub/spec.md` | 수정 |
| `docs/features/agent/agent-skill/README.md` | 수정 |
