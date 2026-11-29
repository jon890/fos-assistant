# Phase 02. 맡긴 일 카드의 그만두기 API

**Execution profile**: standard

## 목표

`POST /api/v1/chat/conversations/{conversationId}/tasks/{taskId}/stop` 으로 맡긴 일 카드 하나를 그만둔다. 기다리는 승인은 거절로 닫고, 승인한 실행이 돌면 아무것도 바꾸지 않으며, 그 카드의 실행만 멈춘다.

**범위 외**: 이동만 하는 정리(phase-01), 화면의 「⋯」 메뉴와 확인 창(phase-03), 화면 넘기기(phase-04), 보관함 대화의 기다리는 것(PR1).

## 컨텍스트

**요구사항**: REQ9

**근거 문서**: `docs/features/single-chat-ui/spec.md` 의 REQ9, DECISION11, DECISION28, DECISION38. `docs/features/single-chat-ui/design.md` 의 「그만두기(PR4)」, 「실패와 일관성」 의 그만두기 세 줄, DECISION22, DECISION23. 카드의 상태 모델은 `docs/features/mobile-default-chat/design.md` 의 「맡긴 일 카드의 상태 모델」 이 갖는다.

이 대화를 보지 못한 구현자가 알아야 할 것이다.

- 카드는 저장하지 않는다. `connector/handoff/application/DelegatedTaskCards.cards(user, conversationId)` 가 실행 줄과 판정 줄(`TaskActionRow`)에서 만든다. 카드 열쇠 `taskId` 는 기준 실행 번호다. 기준 실행은 turn 이 바로 맡긴 실행(`parentExecutionId != null`)이거나, 비서가 플러그인을 바로 불러 넘기기가 생긴 turn 의 루트 실행이다. 「다 했어요」 로 이어 간 turn 의 루트(묶인 turn)와 그 트리 전체도 그 카드에 든다(`Tasks.keyOf`, `Tasks.boundTo`).
- 카드 상태는 `DelegatedTaskCards.state(...)` 가 정한다. 카드에 든 실행 가운데 하나라도 `RUNNING` 이면 진행 중이 앞선다. 모두 끝났고 실행이 `CANCELLED` 이거나 마지막으로 닫은 넘기기의 까닭이 `HandoffOutcome.STOPPED` 이면 `TaskCardState.STOPPED` 다.
- 카드의 `approvalIds` 는 지금 `TaskActionRow.shownApproval()`(`PENDING`, `EXECUTING`, `WAITING`, `UNKNOWN`)만 담는다. 그래서 그만둬 거절한 승인은 카드 안에서 사라진다. 스펙 REQ9 는 「그 카드에 승인 카드가 있었으면 거절됨으로 바뀐다」 이다. 웹의 `useApprovalList.renderAttached` 는 대화의 끝난 승인 줄(최근 20개)도 그릴 수 있다.
- 넘기기 닫기는 `ConnectorHandoffs.close(action, releaseTab, outcome)` 다. 열린 줄에만 적는 조건부 갱신이고, 알림 읽음과 `ConnectorActionChanged` 를 커밋 뒤에 낸다.
- 승인 줄의 시스템 거절은 `ConnectorAction.refuse(reason, now)` 다(상태 `REJECTED`, `errorCode` 에 까닭). 연결을 바꿀 때 쓰는 `ConnectorActionLifecycle.rejectPendingFor` 가 같은 모양으로 줄을 잠그고 `signals.publishAfterCommit` 으로 사건을 낸다. 승인(`ConnectorActionApproval.beginApproval`)은 사용자 행, 승인 줄 순으로 잠그고 실행 줄은 잠그지 않는다.
- 위임 실행 멈추기는 phase-01 이 정리한 `DelegationRuns.stopWithoutWaiting(execution)` 다. `stopRunningChildrenOf(root)` 는 루트 아래 모든 맡긴 자식을 멈추고 전달 표시까지 적으므로 쓰지 않는다(설계 DECISION22).
- 대화 turn 멈추기는 `chat/turn/application/ChatService.stop(user, executionId)` 다. 사용자가 「중지」 를 누를 때의 길이고, 그 turn 의 대기 줄도 멈춘다(`ChatTurnStopper`). `connector` 는 `chat` 위 층이라 부를 수 있다.
- 결과 전달 질의 `AgentExecutionRepository.findUndeliveredResults` 는 `CANCELLED` 를 고르지 않는다. 그래서 멈춘 실행의 결과 도착 줄과 자동 답은 따로 막지 않아도 오지 않는다.
- `ConnectorAction.java` 는 499줄이라(상한 500) 새 까닭 상수를 그 파일에 두지 못한다.
- 테스트의 Hermes 대역은 `StubHermesRunsClient` 다. `onStop` 으로 멈춤 요청을 붙잡을 수 있다. 위임을 실제로 돌리는 준비는 `AgentDelegationServiceTest` 의 `delegate`, `holdUntilStopped`, `awaitFinished` 가 보기다.

## 의도 메모

- **묶인 turn 의 루트는 멈춘다.** 설계 「그만두기」 7 이 루트를 멈추지 않는 까닭은 「그 turn 이 같은 turn 의 다른 카드를 함께 갖는다」 이다. 「다 했어요」 로 이어 간 turn 의 트리는 통째로 이 카드에 속하므로 그 까닭이 맞지 않는다. 멈추지 않으면 그 turn 이 계속 돌고 결과 답이 와서 스펙 REQ9 를 어긴다. 그래서 `RUNNING` 인 묶인 루트는 커밋 뒤 `ChatService.stop` 으로 멈춘다. 그 대화의 대기 줄도 멈추는 것은 「중지」 단추와 같다. 기준 실행이 turn 의 루트인 카드(비서가 플러그인을 바로 부른 카드)의 그 루트는 설계대로 멈추지 않는다
- **바꿀 것이 없으면 `ALREADY_ENDED` 다.** 잠근 뒤 거절할 `PENDING` 승인, 열린 넘기기, 멈출 실행(멈추는 중 집합에 없는 `RUNNING`)이 모두 없으면 이 요청은 아무것도 하지 않으므로 `ALREADY_ENDED` 와 지금 카드로 답한다
- **두 창의 동시 그만두기.** 기준 실행 줄의 쓰기 잠금(`lockById`)으로 줄을 세운다. 멈춤은 커밋 뒤에 보내므로 앞 요청이 커밋한 직후에는 실행이 아직 `RUNNING` 일 수 있다. 그래서 `DelegatedTaskStop` 이 멈추는 중인 카드 번호를 JVM 안 집합에 잠금 안에서 넣고 멈춤이 끝나면 뺀다. 뒤 요청은 그 번호를 보면 `ALREADY_ENDED` 다. 서버 하나를 전제로 한 `AgentDelegationService.rootLocks` 와 같은 전제다. 집합에서 빼는 `finally` 는 트랜잭션 실행까지 감싸 롤백돼도 남지 않게 한다
- **멈춘 뒤 한 번 더 닫는다.** 커밋과 실제 멈춤 사이에 그 실행이 새 `PENDING` 승인이나 넘기기를 만들 수 있다. 멈춤이 끝난 뒤 짧은 트랜잭션 하나에서 그 카드의 `PENDING` 승인과 열린 넘기기를 한 번 더 닫는다. 이때는 `EXECUTING` 이 있어도 되돌리지 않는다(이미 멈춘 뒤다)
- **`UNKNOWN` 승인.** 실행했지만 결과를 모르는 줄이라 거절할 수 없다. 그만두기를 막지 않고 그대로 둔다. 그 카드는 `needsAction` 때문에 확인 필요로 남을 수 있고, 화면은 phase-03 에서 그만둔 카드로 보인다
- 넘기기는 `releaseTab = true` 로 닫는다. 「그만할래요」 단추는 뒤따르는 글을 받은 에이전트가 탭을 닫지만, 그만두기는 글을 보내지 않으므로 남긴 탭을 놓을 쪽이 없다
- `WAITING` 승인 줄은 바꾸지 않는다(설계 DECISION23). `EXECUTING` 만 「마무리하는 중」 이다
- 승인 줄 여럿은 번호 순으로 잠근다. 연결 변경 쪽 잠금(`findByUserIdAndConnectorIdAndStatusForUpdate`)과 순서를 맞춰 교착을 줄인다
- 거절에 피드백 사건(`DecisionFeedbackRecorder`)은 남기지 않는다. 사람이 그 승인 카드를 보고 거절한 것이 아니라 일을 그만둔 것이어서, 지금 시스템 거절(`refuse`)과 같게 둔다
- 멈출 실행마다 최대 `STOP_WAIT`(5초)씩 기다리므로 응답이 그만큼 늦을 수 있다. 화면은 확인 창의 「그만두기」 단추를 누르는 동안 로딩으로 둔다
- 기각: 카드 상태를 새 칸에 저장하기. 지금 상태 모델이 `CANCELLED` 와 `STOPPED` 로 이미 정한다

## 작업 항목

### 1. `AgentDelegationService.java` 의 `stopSubtree`

`public void stopSubtree(Long executionId)` 를 더한다. 부르는 쪽이 Control Plane 이라 `canQuery` 를 거치지 않는다. 그 실행의 루트(`treeRootId`)로 `executions.findByRootExecutionId(root)` 를 읽고, 그 실행과 `parentExecutionId` 를 따라 그 아래에 있는 `RUNNING` 실행마다 `runs.stopWithoutWaiting` 을 부른다. 그 실행이 이 서버에서 돌면 `RunningDelegation.awaitEnded(STOP_WAIT)` 로 기다린다. 전달 표시는 적지 않는다. 부모 사슬이 순환해도 멈추게 방문한 번호를 센다.

### 2. `ConnectorActionLifecycle.java`, `ConnectorActionService.java` 의 카드 승인 거절

- `ConnectorActionLifecycle` 에 `public static final String TASK_STOPPED = "task_stopped";` 를 두고 Javadoc 에 「맡긴 일을 그만둬 닫은 줄의 까닭」 이라고 적는다.
- 같은 클래스에 `int refusePendingOfTask(Long userId, Collection<UUID> actionIds, boolean refuseIfExecuting, Instant now)` 를 더한다. 트랜잭션 안에서만 부른다. 줄을 번호 순으로 `actions.findByPublicIdForUpdate` 로 잠그고 사용자 번호가 같은 줄만 본다. `refuseIfExecuting` 이 참이고 하나라도 `EXECUTING` 이면 아무것도 바꾸지 않고 -1 이다. 아니면 `PENDING` 줄만 `refuse(TASK_STOPPED, now)` 로 닫고 `signals.publishAfterCommit(actions.saveAll(...))` 한 뒤 닫은 줄 수다.
- `ConnectorActionService` 에 같은 이름의 public 위임 메서드를 둔다(Javadoc 에 부르는 쪽이 트랜잭션을 연다고 적는다).

### 3. `DelegatedTaskCards.java` 와 `TaskExecutionRepository.java`

- `TaskExecutionRepository` 에 `@Lock(LockModeType.PESSIMISTIC_WRITE) @Query("select e from AgentExecution e where e.id = :id") Optional<AgentExecution> lockById(@Param("id") Long id)` 를 더한다. Javadoc 에 「쓰지 않고 잠그기만 한다」 고 적는다.
- 그만둔 카드(`TaskCardState.STOPPED`)의 `approvalIds` 에 그 카드의 `REJECTED` 승인 줄도 넣는다. 다른 상태의 카드는 지금 그대로다. `TaskCardView.approvalIds` 의 Javadoc 을 고친다.
- package-private `Optional<Task> task(CurrentUser user, Long conversationId, Long taskId)` 를 더한다. `cards()` 와 같은 읽기로 카드를 만들고 package-private record `Task(TaskCardView card, List<TaskActionRow> rows, List<Long> delegations, List<Long> turns)` 로 돌려준다. `cards()` 의 결과는 바뀌지 않게 공통 부분을 나눈다.
  - `delegations` 는 멈출 맡긴 실행이다. 기준 실행이 맡긴 실행이면 그 번호, 그리고 묶인 turn 의 루트가 바로 맡긴 실행(`parentExecutionId` 가 그 루트이고 `delegationKey` 가 있는 것)이다
  - `turns` 는 `RUNNING` 인 묶인 turn 의 루트 번호다. 기준 실행이 turn 의 루트인 카드의 그 루트는 넣지 않는다

### 4. 새 `DelegatedTaskStop.java` 와 DTO, `ConnectorHandoffController.java`

- `connector/handoff/application/dto/TaskStopResult.java`(enum `STOPPED`, `ALREADY_ENDED`, `APPROVED_RUNNING`)와 `TaskStopView.java`(record `TaskStopView(TaskStopResult result, TaskCardView card)`)를 만든다. `card` 는 답을 낼 때 새 트랜잭션에서 다시 읽은 카드다.
- `connector/handoff/application/DelegatedTaskStop.java`(@Service). `TaskStopView stop(CurrentUser user, Long conversationId, Long taskId)`:
  1. `TransactionTemplate` 안에서 `lockById` 로 기준 실행을 잠근다. 사용자나 대화가 다르면 `CONVERSATION_NOT_FOUND`
  2. `DelegatedTaskCards.task` 로 카드를 다시 만든다. 없으면 `CONVERSATION_NOT_FOUND`. 끝 상태(`SUCCEEDED`, `FAILED`, `STOPPED`)이거나 멈추는 중 집합에 있으면 `ALREADY_ENDED`
  3. 카드 줄의 승인 공개 번호로 `refusePendingOfTask(..., stopIfExecuting = true, ...)`. 거짓이면 `APPROVED_RUNNING`
  4. 열린 넘기기마다 `ConnectorHandoffRepository.findByPublicId` 로 읽어 `ConnectorHandoffs.close(action, true, HandoffOutcome.STOPPED)`
  5. 거절한 승인, 닫은 넘기기, `RUNNING` 인 `delegations`, `turns` 가 모두 없으면 `ALREADY_ENDED`. 있으면 카드 번호를 멈추는 중 집합에 넣는다
  6. 커밋한 뒤 `delegations` 마다 `AgentDelegationService.stopSubtree`, `turns` 마다 `ChatService.stop(user, rootId)`(예외는 로그만)
  7. 멈춘 뒤 짧은 트랜잭션에서 그 카드의 `PENDING` 승인을 `stopIfExecuting = false` 로 거절하고 열린 넘기기를 닫는다
  8. `finally` 에서 집합에서 빼고, 카드를 다시 읽어 `STOPPED` 로 답한다
- `ConnectorHandoffController` 에 `@PostMapping("/api/v1/chat/conversations/{conversationId}/tasks/{taskId}/stop") public TaskStopView stop(@PathVariable UUID conversationId, @PathVariable Long taskId)` 를 더한다. 대화는 지금처럼 `conversations.requireOwnId` 로 확인한다.

### 5. 이 phase 를 검증하는 테스트

- 새 `backend/src/test/java/com/bifos/assistant/connector/handoff/DelegatedTaskStopTest.java`(`@BackendIntegrationTest`). 실행 줄과 판정 줄은 `DelegatedTaskCardsTest` 처럼 직접 넣고, 실제로 멈추는 사례는 `StubHermesRunsClient` 로 붙잡은 위임을 쓴다. 사례:
  - 진행 중 맡김을 그만두면 `STOPPED` 이고 그 실행이 `CANCELLED` 로 끝나며, 카드가 `STOPPED` 이고 `findUndeliveredResults` 가 그 실행을 고르지 않는다
  - 카드의 `PENDING` 승인은 `REJECTED` 와 `error_code = task_stopped` 이고 그만둔 카드의 `approvalIds` 에 남는다. 열린 넘기기는 `handoff_outcome = STOPPED` 로 닫힌다
  - `EXECUTING` 승인이 있으면 `APPROVED_RUNNING` 이고 승인 줄, 넘기기, 실행이 모두 그대로다
  - `WAITING` 승인은 바뀌지 않고 넘기기만 닫힌다
  - 끝난 카드는 `ALREADY_ENDED` 와 그 카드를 돌려준다
  - 동시 그만두기: `StubHermesRunsClient.onStop` 으로 첫 요청의 멈춤을 붙잡은 채 둘째 요청을 보내면 둘째는 `ALREADY_ENDED` 이고, 풀면 첫째는 `STOPPED` 이며 Hermes 중지는 한 번만 간다
  - 같은 turn 이 둘을 맡긴 뒤 하나를 그만두면 다른 하나는 `RUNNING` 그대로이고 끝나면 `findUndeliveredResults` 가 고른다
  - 손자 실행도 멈춘다(Hermes 에 중지가 간다)
  - 기준 실행이 turn 의 루트인 카드는 넘기기만 `STOPPED` 로 닫히고 그 루트 실행은 멈추지 않는다
  - 「다 했어요」 로 이어 간 turn 이 도는 카드를 그만두면 그 turn 이 멈춘다(`ChatService.stop` 의 길, 대화의 도는 turn 대역으로 확인)
  - 바꿀 것이 없는 카드(열린 넘기기와 승인이 닫혔고 멈출 실행이 없음)는 `ALREADY_ENDED` 다
  - 다른 대화의 카드 번호와, 내 대화 주소에 다른 사용자의 카드 번호를 넣으면 `CONVERSATION_NOT_FOUND` 다
  - 실제 HTTP: 그만두기 경로를 주인의 세션으로 불러 `{"result": "STOPPED", "card": {...}}` 모양을 받는다(`backend/src/test/java/com/bifos/assistant/connector/handoff/ConnectorHandoffEndpointTest.java` 의 HTTP 준비를 따른다. 세션 인증 HTTP 준비가 그 파일에 없으면 같은 폴더의 다른 사용자 API 테스트의 준비를 쓴다)
- `backend/src/test/java/com/bifos/assistant/orchestration/AgentDelegationServiceTest.java` 에 `stopSubtree` 사례 하나를 더한다. 맡긴 실행 둘 가운데 하나에 부르면 그것만 `CANCELLED`, 다른 하나는 `SUCCEEDED` 이고 `resultDeliveredAt` 이 비어 있다.

### 6. 문서

- `docs/features/mobile-default-chat.md` 의 「맡긴 일 카드」 에 그만두기 한 단락을 더한다(그만두기가 하는 일과 세 답, 승인과의 관계는 설계를 가리킨다). `covers:` 에 `DelegatedTaskStop.java` 를 더한다.
- `backend/docs/data-schema.md` 의 `connector_action` 「시스템이 실행하지 않고 끝낸 `REJECTED` 줄」 문장에 맡긴 일을 그만둬 닫은 줄도 든다고 적는다(그 값의 원본은 `ConnectorActionLifecycle.TASK_STOPPED` 라고 덧붙인다).
- `docs/features/single-chat-ui/design.md` 「그만두기(PR4)」 를 구현과 맞춘다. 묶인 turn 의 루트 멈춤, 바꿀 것이 없으면 `ALREADY_ENDED`, 멈추는 중 집합, 멈춘 뒤 한 번 더 닫기, `UNKNOWN` 승인, 그만둔 카드의 거절된 승인, 넘기기의 `releaseTab` 을 적는다. 「검증 전략」 REQ9 행의 「결과 전달을 적어 자동 답이 없다」 를 「결과 전달 대상에서 빠져 자동 답이 없다」 로 고친다(같은 문서 「그만두기」 의 「결과 전달은 따로 적지 않는다」 와 맞춘다). 고치기 전 코디네이터에게 알린다(공통 규칙 「구현이 docs 계약과 달라지면」).

## 검증

```bash
cd backend && java -version
cd backend && ./gradlew test --tests '*DelegatedTaskStopTest' --tests '*DelegatedTaskCardsTest' --tests '*AgentDelegationServiceTest' --tests '*ConnectorActionServiceTest' --tests '*ConnectorHandoffEndpointTest'
cd backend && ./gradlew qualityCheck
node scripts/checks/check-file-length.mjs
```

Gradle 은 공통 규칙의 무거운 검사 대기열(`orch slot heavy`)로 감싸 돌린다. 기대값은 모두 종료 코드 0 이다.

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/orchestration/application/AgentDelegationService.java` | 수정 (`stopSubtree`) |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorActionLifecycle.java` | 수정 (`TASK_STOPPED`, `refusePendingOfTask`) |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorActionService.java` | 수정 (`refusePendingOfTask`) |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/DelegatedTaskCards.java` | 수정 (`task`, 그만둔 카드의 거절된 승인) |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/dto/TaskCardView.java` | 수정 (Javadoc) |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/DelegatedTaskStop.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/dto/TaskStopResult.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/dto/TaskStopView.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/dto/TaskStopTarget.java` | 신규 (구조 규칙이 서비스 안 공개 중첩 타입을 막아 `task` 의 답을 dto 로 둔다) |
| `backend/src/main/java/com/bifos/assistant/connector/action/infra/ConnectorActionRepository.java` | 수정 (`findByUserIdAndPublicIdInForUpdate`, 승인 줄을 번호 순으로 잠근다) |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/infra/TaskExecutionRepository.java` | 수정 (`lockById`) |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/presentation/ConnectorHandoffController.java` | 수정 (그만두기 경로) |
| `backend/src/test/java/com/bifos/assistant/connector/handoff/DelegatedTaskStopTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/orchestration/AgentDelegationServiceTest.java` | 수정 (`stopSubtree` 사례) |
| `docs/features/mobile-default-chat.md` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
| `docs/features/single-chat-ui/design.md` | 수정 |
