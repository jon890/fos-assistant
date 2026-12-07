# Phase 03. 판단 서비스가 결과를 steer, 대기, 중지, 맡긴 일 그만두기로 보낸다

**Execution profile**: standard

## 목표

대기 글을 더할 때 판단 표시를 붙이고, 대화마다 하나씩 판단을 돌려 그 결과를 설계 "판단 결과를 보내기" 표대로 반영한다. 같은 글을 두 번 넣지 않고, 결과는 대화 줄 잠금 안에서 그 글이 아직 `JUDGING` 이고 `judgedSince` 가 같을 때만 반영한다(rule-68).

**범위 외**: "지금 반영" API(phase 04), 맡긴 일 구역(phase 05).

## 컨텍스트

**요구사항**: REQ1, REQ2, REQ4, REQ5, REQ6

**근거 문서**: `docs/features/chat/mid-turn-message/design.md` 의 "판단할 글", "대화마다 하나씩", "판단 결과를 보내기", "중지", "맡긴 일 하나 그만두기", "실패와 일관성"

- 더하기: `chat/nextturn/application/PendingMessageService.enqueue`. 지금은 줄이 비었을 때만 `steering` 을 세운다. 이 조건을 없애고 판단 대상이면 `JUDGING` 과 `judgedExecutionId` 를 같은 잠금 안에서 붙인다.
- steer: `SteerService.steer` 에 루트 실행 번호를 받아 지금 turn 과 같을 때만 보낸다. 거절은 `SteerLedger.reject` 가 설정이 켜졌으면 `LATER` 로 둔다.
- 중지: `ChatService.stop(CurrentUser, executionId)`(`ChatTurnStopper.stop`). 정리는 `SteerLedger.settle` 이 turn 끝에서 같은 트랜잭션으로 "멈추는 중" 글을 바꾼다(`settleRows` 의 조기 반환 앞).
- 다음 차례: `NextTurnDispatcher.tryPending` 이 `blockedBySteering`(phase 01 에서 넓힘)으로 붙잡고, 판단을 마친 쪽이 `tryNext` 를 부른다.
- 맡긴 일 목록과 그만두기 포트 `chat/turn/application/port/OpenWorksSource`(`openWorks(userId, conversationId)`, `stop(user, conversationId, cardKey)`)를 `connector.handoff` 가 `DelegatedTaskCards`, `DelegatedTaskStop.stop`, `SubtaskScheduler.stopWork` 로 구현한다. `connector/handoff/application` 은 클래스 상한(30)에 닿아 있고 application 아래 하위 패키지는 dto 와 port 뿐이며(rule-71) `orchestration` 은 `connector.handoff` 를 부르지 못한다. 그래서 그만두기를 맡은 `DelegatedTaskStop` 이 포트를 구현한다. 지금 turn 의 루트가 딸린 turn 에 든 카드는 목록에서 뺀다.
- 입력의 맡긴 일 제목과 질문, 입력창이 아닌 조각은 `ExternalData.wrap` 으로 감싼다. 항목마다 길이 상한: 도는 답의 요청 1000자, 앞 글과 이미 넣은 글 하나마다 500자, 맡긴 일 목록 전체 3000자, 새 글은 대기 글 상한(8000자) 그대로. 넘으면 앞부분을 남기고 자른 표시를 붙인다.

## 작업 항목

#### 1. `MidTurnJudgeService`(chat/nextturn)

- `mark(conversation, text, requested, replyMessageId, resume)` 판단 대상 조건(설계 "판단할 글" 표).
- `start(conversationId)` 대화마다 가상 스레드 하나(`BackgroundTasks`), `Thread.isAlive` 로 살아 있는지 본다. 남은 `JUDGING` 이 없어 끝날 때 번호를 빼고 줄을 다시 읽는다. 띄우지 못하면 판단 실패로 steer.
- 판단 하나: 잠금 안에서 `judgedSince` 를 찍고, 입력을 만들고, `MidTurnJudgeRuns` 를 부르고, 결과를 같은 `judgedSince` 일 때만 반영한다. `finally` 에서 반영 못 한 표시를 steer 나 `LATER` 로 정리한다.
- 반영: `judgedExecutionId` 의 turn 이 지금 turn 이고 `steerLock` 안에서 `steerSettled` 가 거짓이면 "답이 아직 돈다", 아니면 "답이 끝났다". 표의 각 칸을 구현한다. Hermes 호출과 중지는 잠금 밖이다.
- `INTENT_JUDGED` 의 `applied` 를 적는다.

### 2. `SteerLedger` 멈추는 중 글의 정리

중지로 끝났으면 `STOPPING` 은 그 turn 안의 `STOPPED` 행(대기 줄에서 뺌), `STOPPING_THEN_SEND` 는 `SEND_FIRST`. 중지가 아닌 끝이면 순수 중지는 줄이 멈췄으면 `STOPPED`, 아니면 `ALREADY_DONE` 행이고, 이어서 할 요청은 `SEND_FIRST` 나 `CARRY`. `ChatMessage.fromSteer` 로 행을 만든다.

### 3. 기동 정리와 지연 정리

`SteerLedger.onStartup` 자리에서 남은 `JUDGING` 은 `LATER`, 멈추는 중은 멈춘 줄의 보통 글로 바꾼다. 판단을 시작할 때 `judgedSince + 판단 상한 + steer 상한 + 중지 상한` 에 한 번 도는 지연 작업을 예약하고, `tryPending` 도 스레드가 없을 때 그 시각을 지난 표시를 정리한다.

### 4. 취소 막기

`PendingMessageService.cancel` 이 `JUDGING`, `STOPPING`, `STOPPING_THEN_SEND` 를 `CONVERSATION_BUSY` 로 거절한다.

### 5. 포트 `OpenWorksSource` 와 구현

카드 열쇠 `task:<taskId>`, `work:<workId>`. 상태 `RUNNING`, `NEEDS_ACTION` 만 든다.

### 6. 테스트

`MidTurnJudgeServiceTest`(판단 대상 조건마다, 대화마다 하나씩 차례, 앞 글을 입력에 넣음, 스레드가 끝나는 순간 들어온 글, 판단 도중 정리나 취소가 글을 바꾸면 결과를 버리고 `applied` 가 빔, 판단 실패를 다시 판단하지 않음), 통합 테스트 `MidTurnJudgeFlowIntegrationTest`(Stub Hermes 로 steer 요청 본문이 그 글, 거절이면 `LATER`, 실패와 시간 초과는 steer, 순수 중지는 행만 남고 새 실행 없음, 이어서 할 요청은 그 글만 다음 차례이고 다른 대기 글은 멈춤, 판단 중 답이 끝나면 `CARRY` 와 조각 `line`, 판단 중 다른 turn 이 열려도 건드리지 않음, 멈추지 못하면 steer, 중지 사이 답이 먼저 끝나면 `ALREADY_DONE`, 판단 중 중지 단추, `SEND_FIRST` 묶음만 줄에서 빠져 남은 글이 다시 들어가지 않음, 맡긴 일 두 종류와 딸린 카드 제외를 대역으로), 설정 꺼짐이면 지금 대기열 그대로.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests '*MidTurnJudge*' --tests '*SteerLedger*' --tests '*SteerService*' --tests '*PendingMessage*' --tests '*NextTurnDispatcher*'
cd backend && orch slot heavy -- ./gradlew :app:test --tests '*MidTurn*' --tests '*Steer*' --tests '*PendingMessage*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/chat/nextturn/application/MidTurnJudgeService.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/chat/nextturn/application/PendingMessageService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/nextturn/application/SteerService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/nextturn/application/SteerLedger.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/nextturn/application/NextTurnDispatcher.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/port/OpenWorksSource.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/DelegatedTaskStop.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/chat/nextturn/application/MidTurnJudgeServiceTest.java` | 신규 |
| `backend/app/src/test/java/com/bifos/assistant/chat/MidTurnJudgeFlowIntegrationTest.java` | 신규 |
