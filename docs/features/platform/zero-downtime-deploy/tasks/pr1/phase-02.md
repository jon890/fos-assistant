# Phase 02. 끊길 일 세기와 실행을 여는 세 갈래의 검사

**Execution profile**: standard

## 목표

각 기능이 끊길 일을 세고, 사람 요청, 자동 실행, 이어지는 실행의 시작 자리와 Hermes 제출 네 자리가 `DeployIntake` 를 본다.

**범위 외**: 상태와 운영 요청(phase 1), 정상 종료(phase 3), 화면(phase 4).

## 컨텍스트

**요구사항**: REQ1, REQ2, REQ3, REQ4

**근거 문서**: `docs/features/platform/zero-downtime-deploy/design.md` 의 "막는 세 갈래와 마지막 그물", "끊길 일", "경합"

- 끊길 일: `usage` 는 `UserExecutionLimiter` 의 RUNNING 줄, 원격 끝 기다림, turn 자리를 종류별로 센다. `chat` 은 `TurnCancellation` 의 열린 turn 잠금과 `DelegationWakeService.conversationsToWake`, `DELIVERING` 인 전달을 센다. `connector` 는 `EXECUTING` 승인 줄을 센다.
- 이어지는 실행은 모두 `NextTurnDispatcher.tryNext` 를 지난다(대기 글, 위임 깨우기와 재시도, `ConnectorActionListener` 의 승인 결과). 그 자리 하나에서 `admitFollowUp` 을 본다. 미룬 대화는 `DeployIntakeReopened` 때 `dispatchAfterStartup` 과 같은 일을 다시 한다.
- 자동 실행: `TaskRunStarter.startQueued` 는 맨 앞에서, `EventWatchPoller.runScheduled` 는 사건 목록을 읽기 전에, `StarterSuggestionService.launch` 는 실행을 띄우기 전에 `admitAuto` 를 본다.
- 입장권은 시작이 turn 잠금이나 실행 줄에 잡힐 때까지 쥔다. turn 잠금과 실행 줄은 끊길 일로 센다.

## 의도 메모

- `ConnectorHandoffController` 의 로그인 요청 다섯은 막지 않는다. 열린 로그인 탭에서 사람 손을 대신 넣을 뿐 Hermes 실행이나 승인한 외부 호출을 새로 열지 않고, 그 뒤 이어지는 turn 은 `tryNext` 의 검사를 탄다. 설계 표에 까닭을 적는다.
- `@PostMapping`, `@PutMapping`, `@PatchMapping` 전수를 표와 대조한 결과는 `OpensRunCoverageTest` 가 annotation 목록으로 고정한다.

## 작업 항목

### 1. `@OpensRun` 과 interceptor

`deploy/presentation/OpensRun`, `OpensRunInterceptor`(입장권을 받아 `afterCompletion` 에 닫는다), `DeployWebConfig`. 설계 표의 메서드에 붙인다.

### 2. 끊길 일 구현

`usage`, `chat`, `connector` 의 `InterruptibleWork` 구현.

### 3. 자동 실행과 이어지는 실행의 검사, 그물

위 컨텍스트의 자리. 그물은 `ChatRunEvents.submit`, `AgentRunner`, `StarterSuggestionService.generate`, `RoomContext.summarize` 의 제출 직전에 `checkSubmit` 을 부른다.

### 4. 테스트

`DeployIntakeApiTest`(요청 거절과 막지 않는 요청), `OpensRunCoverageTest`, `DeployIntakeFollowUpTest`(REQ4), 예약 발화 미룸(REQ2), 끊길 일 수(REQ3).

## 검증

```bash
cd backend && ./gradlew test --tests '*DeployIntake*' --tests '*OpensRun*' --tests '*ArchitectureRules*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/deploy/presentation/OpensRun.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/deploy/presentation/OpensRunInterceptor.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/deploy/presentation/DeployWebConfig.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/application/ExecutionInterruptibleWork.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/application/UserExecutionLimiter.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/nextturn/application/ChatInterruptibleWork.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/ConnectorInterruptibleWork.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/nextturn/application/NextTurnDispatcher.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/TurnCancellation.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/ChatRunEvents.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/room/application/RoomContext.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/starter/application/StarterSuggestionService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/AgentRunner.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/task/application/TaskRunStarter.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/task/application/EventWatchPoller.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/presentation/ChatController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/nextturn/presentation/PendingMessageController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/presentation/ConnectorActionController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/presentation/SkillDelegationController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/presentation/ProactiveCheckController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/admin/quality/presentation/QualityAdminController.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/deploy/DeployIntakeApiTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/deploy/OpensRunCoverageTest.java` | 신규 |
