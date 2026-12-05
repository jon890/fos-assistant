# Phase 02. 멈춤의 지금 상태를 읽고 다시 시키려고 넘기기를 닫는 입구

**Execution profile**: deep

## 목표

`task` 가 [이어 하기] 를 판정하려고 부를 `connector` 의 공개 입구를 만든다. 승인과 넘기기 줄의 지금 상태, 넘기기를 이어 갈 수 있는지(탭과 연결), 다시 시키려고 넘기기를 닫거나 하위 작업을 그만두는 일이다.
선택 카드는 답하지 않은 첫 카드가 몇 번째인지 함께 돌려줘 화면이 그 카드로 가게 한다.

**범위 외**: 판정 표와 API(phase-03), 다시 시키는 흐름(phase-04).

## 컨텍스트

**요구사항**: REQ6, REQ8

**근거 문서**: `docs/features/proactive/resume-yesterday/design.md` 의 "책임과 경계" 의 `StoppedWorkReads`, "이어 하기 API(PR2)" 의 판정 표, "다시 시키기(PR2)" 2번

- `backend/src/main/java/com/bifos/assistant/connector/handoff/application/StoppedWorkReads.java` 는 PR1 이 만든 읽기 입구다. `place` 는 CDP 를 부를 수 있어 트랜잭션 밖에서만 부른다.
- 넘기기를 이어 갈 수 있는지는 `HandoffButtons.blocked(ConnectorAction)`(private) 이 정한다. 연결이 끊겼으면 `CONNECTION_GONE`, 탭이 필요한 넘기기의 탭이 사라졌으면 `TAB_GONE` 이다. `keepsTab` 도 같은 파일에 있다.
- 넘기기 닫기는 `ConnectorHandoffs.close(action, releaseTab, HandoffOutcome)` 의 조건부 update(`closedAt is null`)다. 이미 닫혔으면 거짓이다.
- 하위 작업 실행의 넘기기는 `SubtaskExecutionRepository.findSubtaskId(originExecutionId)` 가 null 이 아니고, 그만두기는 `SubtaskScheduler.stopSubtask(userId, subtaskId)` 이다(`HandoffButtons.closeOfSubtask` 의 "그만할래요" 길). 답은 `SubtaskStopResult`(`STOPPED`, `ALREADY_ENDED`, `APPROVED_RUNNING`)다.
- 답하지 않은 선택 카드는 `backend/src/main/java/com/bifos/assistant/chat/reply/application/OpenAsks.java` 가 `AskAnswers.states` 로 고른다. `AskState.answered()` 가 카드마다 답했는지다.

## 의도 메모

- 판정 함수는 `HandoffButtons` 와 새 입구가 함께 쓰도록 같은 패키지의 package-private 클래스 `HandoffResumability` 로 옮긴다. `HandoffButtons` 의 동작은 바꾸지 않는다(기존 `HandoffButtonsConnectTest` 와 넘기기 테스트가 그대로 통과해야 한다).
- 맡긴 일 카드와 바로 부른 turn 의 넘기기는 `UNAVAILABLE` 로 닫는다. 하위 작업의 넘기기는 닫지 않고 그 하위 작업을 그만둔다. 닫으면 하위 작업이 "마무리하라" 는 입력으로 깨어나 같은 일을 두 번 한다(설계 DECISION7). 알림 줄은 남기지 않는다. 다시 시키는 글이 곧 대화에 보이기 때문이다.

## 작업 항목

### 1. `HandoffResumability`(신규, package-private)

- `backend/src/main/java/com/bifos/assistant/connector/handoff/application/HandoffResumability.java`. `HandoffButtons.blocked` 와 `keepsTab` 을 옮긴다. 의존은 `ConnectorConnectionRepository`, `BrowserLeftTabs` 다. `Optional<String> blocked(ConnectorAction action)` 를 그대로 둔다.
- `HandoffButtons` 는 이 클래스를 주입받아 부른다. 상수 `TAB_GONE`, `CONNECTION_GONE` 은 `HandoffButtons` 에 남겨도 되고 옮겨도 된다(테스트가 가리키는 쪽을 맞춘다).

### 2. `StoppedWorkReads` 의 상태 읽기

- 새 공개 DTO `backend/src/main/java/com/bifos/assistant/connector/handoff/application/dto/StopActionState.java`: `publicId`, `conversationId`, `originExecutionId`, `status`(`ActionStatus`, 승인 줄이 아니면 null), `acknowledgedAt`, `expiresAt`, `decidedAt`, `need`(`HandoffNeed`, 넘기기가 없으면 null), `handoffClosedAt`, `handoffOutcome`(`HandoffOutcome`). 본문 칸은 담지 않는다.
- `@Transactional(readOnly = true) List<StopActionState> states(Long userId, Collection<UUID> publicIds)`: 그 사용자의 줄만 돌려준다.
- `boolean resumable(UUID publicId)`: 열린 넘기기를 지금 이어 갈 수 있는가. `HandoffResumability.blocked` 가 비면 참이다. CDP 를 부르므로 트랜잭션 밖에서만 부른다고 머리 주석에 적는다. 줄이 없거나 닫혔으면 거짓이다.

### 3. 다시 시키려고 닫는 입구 `StoppedWorkRelease`(신규, 공개)

- `backend/src/main/java/com/bifos/assistant/connector/handoff/application/StoppedWorkRelease.java`, 답 enum `backend/src/main/java/com/bifos/assistant/connector/handoff/application/dto/StopReleaseResult.java`(`CLOSED`, `ALREADY_CLOSED`, `SUBTASK_STOPPED`, `APPROVED_RUNNING`).
- `StopReleaseResult release(CurrentUser user, UUID publicId)`: 그 사용자의 넘기기만 다룬다. 줄이 없거나 남의 줄이거나 넘기기가 아니면 `ApiException(ErrorCode.CONVERSATION_NOT_FOUND)`. 이미 닫혔으면 `ALREADY_CLOSED`. 하위 작업 실행의 넘기기면 `subtasks.stopSubtask(user.id(), subtaskId)` 를 부르고 `APPROVED_RUNNING` 이면 그대로 돌려준다. 그만두기가 넘기기를 닫지 않았으면(`ALREADY_ENDED`) `handoffs.close(action, true, HandoffOutcome.STOPPED)` 로 남은 카드를 닫는다(`closeOfSubtask` 와 같다). 그 밖은 `handoffs.close(action, false, HandoffOutcome.UNAVAILABLE)` 이다.

### 4. `OpenAsk.askIndex`

- `backend/src/main/java/com/bifos/assistant/chat/reply/application/dto/OpenAsk.java` 에 `int askIndex`(답하지 않은 첫 카드의 순번, 0부터)를 더하고 `OpenAsks.of` 가 `AskState.answered()` 에서 채운다. PR1 의 `BriefingStops` 는 이 칸을 쓰지 않으므로 생성 자리만 맞춘다.

### 5. 테스트

- 신규 `backend/src/test/java/com/bifos/assistant/connector/handoff/application/StoppedWorkReleaseTest.java`(통합 테스트, `BackendIntegrationTest` 를 상속하고 하위 작업 그만두기 준비는 `backend/src/test/java/com/bifos/assistant/orchestration/SubtaskStopTest.java` 를 따른다): 바로 부른 turn 의 열린 로그인 넘기기는 `UNAVAILABLE` 로 닫히고 두 번째 호출은 `ALREADY_CLOSED` 다. 하위 작업 실행의 넘기기는 그 하위 작업이 그만둠이 되고 `SUBTASK_STOPPED` 이며 넘기기 닫기 사건으로 다시 실행되지 않는다. 남의 넘기기는 `CONVERSATION_NOT_FOUND`. `states` 가 남의 줄을 빼고, `resumable` 은 연결을 끊은 넘기기에서 거짓이다.
- `OpenAsksTest`: 카드 둘 가운데 첫 카드를 답한 답의 `askIndex` 가 1 이다.
- 기존 `HandoffButtonsConnectTest` 를 그대로 돌려 판정 이동이 동작을 바꾸지 않았음을 본다.

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests 'com.bifos.assistant.connector.handoff.application.StoppedWorkReleaseTest' --tests 'com.bifos.assistant.connector.handoff.application.HandoffButtonsConnectTest' --tests 'com.bifos.assistant.chat.OpenAsksTest' --tests 'com.bifos.assistant.task.BriefingStopsTest'
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew checkstyleMain checkstyleTest
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/HandoffResumability.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/HandoffButtons.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/StoppedWorkReads.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/StoppedWorkRelease.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/dto/StopActionState.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/dto/StopReleaseResult.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/reply/application/dto/OpenAsk.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/reply/application/OpenAsks.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/handoff/application/StoppedWorkReleaseTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/connector/handoff/application/HandoffButtonsConnectTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/OpenAsksTest.java` | 수정 |
