# Phase 02. 대화 경로에서 시작, 준비 시간, 첫 표시, 첫 글자, 답 저장을 잰다

**Execution profile**: standard

## 목표

사람이 보낸 turn 과 답을 받지 못한 질문의 다시 시도(평가 전용 사용자는 예약 문항도)에서 측정을 열고, 제출까지 준비 칸을 재며, 중계 지점에서 첫 표시와 첫 글자를, 답 저장 트랜잭션에서 답 저장 시각을 적는다.

**범위 외**: 종류와 순번, 결과 전달(phase 3). 평가 문항 결과에 시간을 붙이는 것(phase 5).

## 컨텍스트

**요구사항**: REQ1, REQ3, REQ4, REQ8

**근거 문서**: `docs/features/admin/response-time-trends/design.md` 의 "PR1에서 대화 실행을 기록한다", "준비 시간", `docs/features/chat/mid-turn-message/design.md` 의 "다른 작업과의 겹침"

### 측정을 여는 곳

- 판정은 `TurnIntent.responseTimeStart(intent)`(chat 쪽 static 도우미)가 한다. `Fresh` 는 연다(새 글, 한 번에 받는 `send`, 대기 글, 카드가 저장한 글). `Regenerate` 는 앞 답이 없을 때만 연다. `Scheduled` 는 평가 전용 사용자만 연다(`evaluationOnly`). 결과 전달, 살펴보기, 로그인 뒤 이어 가기(DECISION26), 마무리 답은 열지 않는다.
- 실행 줄이 생기는 두 곳(`ChatTurnRunner` 의 모델 해석 실패 경로와 정상 경로, 둘 다 `chatTurnLifecycle.recordQuestion` 옆)에서 `ResponseTimeRecorder.open` 을 부른다. 제출 전에 실패한 실행도 측정에 든다.
- 시작 시각: 새 글과 다시 시도는 `Routed.requestReceivedAt`, 대기 글은 합친 글 가운데 가장 이른 시각이다. 대기 줄의 `createdAt` 과, 돌아온 글(`carriedMessageIds`)이면 그 `chat_message.created_at` 가운데 가장 이른 것이다(`prependCarried` 가 대기 줄 시각을 다시 매기므로 메시지 시각을 본다). `PendingMessages` 가 대기 줄의 가장 이른 시각을 주고 `TurnIntent.Fresh` 가 그 값을 받는다. 다시 준비(`PendingQueueChangedException`)하면 새로 읽은 줄로 다시 계산된다.

### 준비 시간

`PrepTimer` 를 `ChatTurnRunner.runTurn` 이 열고 finally 에서 닫는다. 구간은 다음과 같다.

| 칸 | 경계 |
| --- | --- |
| 앞 turn 대기 | 대기 줄에서 온 글(`runPendingMessages`)만. 시작 시각부터 이 turn 이 대화 잠금을 잡은 때(`TurnHandle.openedAt`)까지. 새 글과 다시 시도는 0 이고, 잠금을 열기 전 몇 밀리초는 그 밖에 든다 |
| 질문 저장 | `chatTurnRouting.saveQuestion` |
| 문맥 조립 | `contextAssembler.assemble` 부터 `assistantName.appendTo` 까지에서 기억 검색을 뺀 것 |
| 기억 검색 | `MemorySearchSection.place` 가 `PrepTimer` 에 남긴 구간 |
| 모델 단계 정하기 | `modelExecutionStart.start` 에 넘기는 resolve 람다 |
| 그 밖 | 나머지 |

`TurnHandle.openedAt` 은 `TurnHandle` 에 시각 칸을 두고 `NextTurnDispatcher` 가 잠금을 연 직후 적는다. `NextTurnDispatcher` 는 지금 `Clock.systemUTC()` 를 직접 만들어 쓰므로 주입받는 `Clock` 빈으로 바꾼다(고정 시계 테스트). 제출 시각은 `ChatRunEvents.submit` 의 `markSubmitted` 와 같은 시각이고, 그때 `recordPrep` 한다. 제출하지 못한 실행은 준비 내역을 적지 않는다. 답하는 중에 보낸 글의 판단을 기다린 구간을 빼는 것은 그 설정이 꺼져 있어 이번 PR 에서 하지 않는다(그 시간은 앞 turn 대기에 든다).

### 첫 표시와 첫 글자

- 첫 표시 후보: `ChatRunEvents.forward` 에서 화면에 흘린 비어 있지 않은 `MESSAGE_INTERIM`, `TOOL_STARTED`, `SUBAGENT_STARTED`, `MESSAGE_DELTA`. 살펴보기는 흘리지 않으므로 후보가 아니다. 맡긴 일 카드의 최초 공개는 `DelegationLineNotifier.onStarted` 가 카드를 낸 때 부모 실행의 첫 표시 후보다. 첫 표시는 되돌리지 않으므로 바로 적는다.
- 첫 글자: `MESSAGE_DELTA` 를 화면에 흘린 시각을 `PendingTurn` 에 후보로 든다. `MESSAGE_INTERIM` 이 앞 조각을 안내로 옮겨 남은 흐른 글이 비면 후보를 지운다. 답을 저장하거나 실패와 중지로 끝날 때 남은 후보를 한 번 적는다.
- 답 저장 시각: `ChatTurnLifecycle.finish` 의 답 저장과 `markAnswered` 를 한 트랜잭션(`TransactionTemplate`)으로 묶는다.

## 의도 메모

- 500줄에 닿은 파일(`ChatService` 499, `ContextAssembler` 498, `ChatTurnRunner` 486)은 기존 줄을 바꾸는 방식으로 늘리지 않는다. `ContextAssembler` 는 고치지 않는다. `chat/turn/application` 은 클래스가 29개라 새 클래스를 두지 않는다.
- `TurnCancellation`(496줄)은 고치지 않는다.

## 작업 항목

### 1. 측정 열기와 시작 시각

`TurnIntent`(판정 도우미, `Fresh` 의 가장 이른 시각), `PendingMessages`, `ChatService`(대기 글 줄 한 곳), `ChatTurnRunner`.

### 2. 준비 시간

`TurnHandle`, `NextTurnDispatcher`, `ChatTurnRunner`, `MemorySearchSection`, `ChatRunEvents.submit`.

### 3. 첫 표시, 첫 글자, 답 저장

`ChatRunEvents.forward`, `PendingTurn`, `DelegationLineNotifier`, `ChatTurnLifecycle.finish`, 실패와 중지 경로.

### 4. 테스트

`ChatResponseTimeTest`(app, 통합, 가짜 Hermes 와 실제 스트림 모양):
- 도구 먼저, 안내 먼저, 글 먼저 스트림에서 세 시각. 서버 시작 사건은 첫 표시가 아니다. 안내로 옮겨진 앞 조각은 첫 글자가 아니다.
- 대기 글 둘을 합치면 먼저 보낸 글의 시각이 시작이고, 앞 turn 대기 칸이 찬다. 대기 없이 보낸 새 글은 대기 칸이 0 이다. 돌아온 글의 원래 메시지가 더 이르면 그 시각이다.
- 다시 시도는 요청 시각이 시작이다. 예약, 결과 전달, 로그인 뒤 이어 가기는 측정하지 않는다.
- 준비 칸 합이 제출까지 시간과 같다. 기억 검색이 문맥 조립에 겹쳐 세지지 않는다.
- 실행 줄이 생긴 뒤 제출 전에 실패하면 측정은 열리고 준비 내역은 없다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :app:test --tests '*ChatResponseTimeTest' --tests '*ChatService*' --tests '*ChatRunEvents*' :app:archTest
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/dto/TurnIntent.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/conversation/domain/PendingMessages.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/ChatService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/ChatTurnRunner.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/TurnHandle.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/nextturn/application/NextTurnDispatcher.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/context/application/MemorySearchSection.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/ChatRunEvents.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/nextturn/application/DelegationLineNotifier.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/ChatTurnLifecycle.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/TurnResponseTimes.java` | 신규 (turn 측정 상태를 실행 번호별로 든다) |
| `backend/core/src/main/java/com/bifos/assistant/usage/responsetime/domain/ResponseTimeMode.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/usage/responsetime/domain/ResponseTiming.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/usage/responsetime/domain/PrepTimer.java` | 수정 (람다로 감쌀 수 없는 구간) |
| `backend/core/src/main/java/com/bifos/assistant/usage/responsetime/application/ResponseTimeRecorder.java` | 수정 (카드 첫 공개) |
| `backend/core/src/main/java/com/bifos/assistant/usage/responsetime/infra/ResponseTimeRepository.java` | 수정 (부모 실행 번호) |
| `backend/core/src/test/java/com/bifos/assistant/chat/turn/application/ChatRunEventsBlockedToolTest.java` | 수정 (생성자 인자) |
| `backend/app/src/test/java/com/bifos/assistant/chat/ChatResponseTimeTest.java` | 신규 |
| `docs/features/admin/response-time-trends/tasks/pr1-server/index.json` | 수정 (current_phase) |
