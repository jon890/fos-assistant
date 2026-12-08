# Phase 03. 차례 줄이 사람 차지를 알고, 가져간 일은 멈췄다가 돌려주면 이어 간다

**Execution profile**: standard

## 목표

차례 줄에 맡아 둔 자리와 답의 사유를 더한다. 사람 차지 동안은 차례를 주지 않고, 가져간 일의 다음 브라우저 호출은 `TAKEN` 으로 멈추며 `HUMAN_BROWSER` 넘기기를 남긴다. 돌려주기는 어디서 누르든 서버가 그 카드를 닫고 이어 간다.

**범위 외**: 승인한 실행의 줄 서기와 기다림 포기(phase 04), 탭 수명(phase 05).

## 컨텍스트

- 지금 줄은 로그인 카드가 차례를 5분 쥐는 `login-hold` 와 `lapsed`, 로그인 잠금이 쥔 쪽을 막는 `lockedByOtherLogin` 을 둔다. 사람 차지가 카드까지 덮으므로 모두 없앤다(설계 DECISION5).
- 열쇠 상태(`BrowserTurnHolders.HolderState`)는 `ACTIVE`, `HANDED`(사람 차지를 만드는 카드), `PARKED`(사람 차지를 만들지 않는 열린 카드), `IDLE`(질문이나 승인을 기다리는 하위 작업), `GONE` 이다.
- 대화의 답을 이어 가는 turn 은 새 루트 실행이라 열쇠가 바뀐다. 맡아 둔 자리는 `handOver` 나 같은 대화 번호로 청한 새 turn 열쇠가 받는다.
- 잠금 순서: 사용자 잠금(`BrowserLoginHold.exclusive`)을 먼저 잡고 줄의 잠금은 그 안에서만 잡는다.
- 빈 순환을 막는다. `BrowserTurns` 는 `BrowserHumanCharge` 를 쓰고 `BrowserOwnership` 은 `BrowserTurns` 를 쓴다. `BrowserHumanHold` 는 차례 줄을 모른다. 가져오기와 돌려주기의 조율(사용자 잠금, `human_held_at`, 줄의 표시, 사건)은 새 빈 `browser/lock/application/BrowserHandovers.java` 가 하고 컨트롤러가 그것을 부른다.
- `connector/handoff/application` 이 클래스 상한이라 `ConnectorBrowserTurnHolders` 를 `connector.browserlock` 으로 옮긴다. 하위 기능 순서상 `browserlock` 이 `handoff` 위라 `handoff` 가 `browserlock` 을 쓰지 않는다.

**요구사항**: REQ6, REQ7, REQ8, REQ9

**근거 문서**: `docs/features/browser/browser-lock/design.md` 의 "차례 줄의 바뀜", "가져오기와 멈춤", "돌려주기와 이어 가기", "카드를 닫기 전의 표시"

## 의도 메모

- `BrowserTurns`(500줄 상한)는 맡아 둔 자리 처리를 `BrowserTurnSeats`(같은 패키지)로 나눈다.
- `TAKEN` 판정과 넘기기 적기는 사용자 잠금 안에서 `human_held_at` 이 아직 있는지 본 뒤 한다. 그사이 돌려줬으면 차례를 그대로 준다(설계 DECISION21).
- 돌려주기의 글은 서버가 `CONTINUE` 를 받은 때만 넣는다. 웹 대화 패널의 돌려주기 글 보내기는 지운다(설계 DECISION17).
- 먼저 살펴보기 트리는 넘기기를 만들지 않고 도구의 답만 준다(설계 DECISION20).

## 작업 항목

### 1. 차례 줄

- `BrowserTurnAnswer` 에 `reason`(`BrowserTurnReason`: `GRANTED`, `OTHER`, `HUMAN`, `TAKEN`, `HANDED`, `GAVE_UP`)을 더한다.
- `BrowserTurns.request/await` 가 대화 번호를 받는다. 사람 차지(`BrowserOwnership.human`) 동안 차례를 주지 않고 쥔 쪽을 맡아 둔 자리(`TAKEN` 이나 `HANDED`)로 옮긴다. 맡아 둔 열쇠가 청하면 그 사유를 답한다.
- `takenOver(userId)`, `givingBack(userId)`, `resuming(userId, key)`, `release(userId, key)` 를 더한다. 사람 차지가 끝나면 맡아 둔 자리, 기다리는 일 순서로 준다. 받을 열쇠가 아직 없는 자리는 `resume-hold`(3분) 동안 쥔 쪽이 된다.
- `BrowserTurnProperties`: `login-hold` 를 `subtask-start-hold`(5분)로 바꾸고 `resume-hold`(3분)를 더한다. `application.yml` 도 맞춘다.
- `waitingText` 를 `다른 작업이 브라우저를 쓰는 중이에요 · 앞에 N건` 으로 바꾼다.

### 2. 열쇠 상태와 승인 카드를 띄운 순간

`ConnectorBrowserTurnHolders` 를 `connector.browserlock` 으로 옮기고 `HANDED`, `PARKED`, `IDLE` 을 답하게 한다. 사람 차지를 만드는 카드는 `ConnectorBrowserHumanCards` 의 판정을 함께 쓴다. 가져오기(`human_held_at`) 뒤에 생긴 `HUMAN_BROWSER` 도 `HANDED` 다.

차례를 쥔 일이 브라우저를 쓰는 승인 카드(화면 조작 카드, 브라우저 플러그인의 승인 카드)를 띄우면 그 순간 차례를 놓는다(스펙 DECISION22). `connector.browserlock` 이 승인 줄의 변경 사건을 듣고 `BrowserTurns.release(열쇠)` 를 부른다.

### 3. 가져간 일의 멈춤

- `mcp/application/port/BrowserTakenNotices.java` 포트와 `connector/browserlock/application/BrowserTakenNoticeWriter.java` 구현. 한 실행 트리에 열린 `HUMAN_BROWSER` 는 하나다.
- `BrowserTurnRequests` 가 사유마다 글을 정하고 `TAKEN` 이면 사용자 잠금 안에서 넘기기를 적는다.
- 하위 작업이 `TAKEN` 을 받으면 브라우저 대기로 옮기지 않는다(열린 `HUMAN_BROWSER` 때문에 `PAUSED`).

### 4. 돌려주기

- `POST /api/v1/browser/give-back` 이 선택 본문 `{handoffId}` 를 받는다(계약 먼저).
- `BrowserHumanHold.giveBack(userId, handoffId)`: 사용자 잠금 안에서 `givingBack` 표시 뒤 읽은 쥔 시각과 같을 때만 비우고, 커밋 뒤 `BrowserGivenBack(userId, heldAt, handoffId)` 를 낸다.
- `connector/browserlock/application/BrowserGiveBackResumer.java`: 카드(그 `handoffId`, 쥔 시각 뒤의 열린 `HUMAN_BROWSER`, 사람 차지를 만드는 열린 카드)마다 넘어간 대화의 답이면 `MOVED_ON`, 아니면 `HandoffButtons` 의 "다 했어요" 길로 닫고 `CONTINUE` 면 정해 둔 글을 대기 메시지나 이어 가는 turn 으로 넣는다. 이어 가는 카드의 일은 `resuming` 으로 맡는다.
- `HandoffButtons`: `HUMAN_BROWSER` 의 "다 했어요" 는 그 카드로 돌려주기를 하고 `RESUMED` 다. 돌려주기가 카드를 닫을 때는 이 분기를 다시 타지 않는 내부 닫기 길(`closeForGiveBack`)을 쓴다. 사건을 받는 쪽에는 `CurrentUser` 가 없으므로 사용자 번호로 다시 만든다. 카드를 닫는 길(돌려주기, 카드의 "다 했어요", 로그인 끝)은 닫기 전에 그 일의 자리를 "돌려주는 중" 으로 표시한다.
- 알림: 가져간 일의 `HUMAN_BROWSER` 넘기기는 지금 규칙대로 다른 대화나 `/browser` 에서 가져갔을 때만 알린다(스펙 DECISION26).
- 웹 대화 패널의 돌려주기 글 보내기(`givenBack` 의 `submit`)를 지운다.

### 5. 테스트

- `BrowserTurnsTest`: 사람 차지 동안 차례를 주지 않고 맡은 순서와 기다리는 일 순서로 줌, `TAKEN`, `HANDED`, 대화 번호로 받기, `handOver` 로 받기, `resume-hold`, `PARKED` 를 올리지 않음, 돌려주는 중 표시가 훑기에 빠지지 않음.
- `BrowserTurnRequestsTest`: 사유마다의 글, `TAKEN` 에서 넘기기를 한 번 적음, 돌려준 뒤면 차례를 줌.
- `BrowserGiveBackFlowTest`(통합): 대화의 답은 대기 메시지 하나, 하위 작업은 메시지 없이 진행, 넘어간 대화의 답은 `MOVED_ON`, 새 글이 온 하위 작업 카드는 이어 감, 옛 `HUMAN_BROWSER` 카드는 화면의 돌려주기가 건드리지 않음, 카드의 "다 했어요" 가 돌려주기, 결제 카드가 열린 동안 누른 돌려주기는 "결제했어요" 길로 닫힘, 가져가기와 돌려주기의 경합에서 이어 가지 못하는 일이 없음, 읽기 전용 대화는 이어 가는 turn.
- `BrowserTurnsTest` 의 승인 카드 사례: 차례를 쥔 일이 승인 카드를 띄우면 차례를 놓는다(`BrowserApprovalCards` 가 `release` 를 부른다).
- 읽기 전용 대화의 이어 가는 turn 은 테스트 환경에서 Hermes 실행이 없어 통합 테스트로 보지 않는다. 사람 계정 왕복에서 본다.

## 검증

```bash
cd backend && ./gradlew :core:test --tests '*BrowserTurnsTest' --tests '*BrowserTurnRequestsTest' --tests '*McpBrowserTurnWaitToolTest'
cd backend && ./gradlew :core:test --tests '*BrowserOwnershipTest' --tests '*HandoffButtons*' --tests '*HandoffLoginTurnsMovedOnTest' --tests '*BrowserLoginDriverTest'
cd backend && ./gradlew :app:test --tests '*BrowserGiveBackFlowTest' --tests '*BrowserTurnFlowTest' --tests '*MovedOnLoginFlowTest' --tests '*WorkTaskCardsTest' --tests '*UserBrowserControllerTest' --tests '*ContractPathsTest' --tests '*ArchitectureRulesTest'
cd web && node --test test/unit/handoff.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/app/src/test/java/com/bifos/assistant/browser/presentation/UserBrowserControllerTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/browser/presentation/UserBrowserScreenControllerTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/connector/browserlock/BrowserGiveBackFlowTest.java` | 신규 |
| `backend/app/src/test/java/com/bifos/assistant/connector/handoff/WorkTaskCardsTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/orchestration/BrowserTurnFlowTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/orchestration/MovedOnLoginFlowTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/orchestration/SubtaskTestSupport.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserHumanHold.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/dto/BrowserTurnAnswer.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/dto/BrowserTurnReason.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/port/BrowserTurnHolders.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/config/BrowserTurnProperties.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/infra/UserBrowserRepository.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/lock/application/BrowserHandovers.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/lock/application/BrowserHumanCharge.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/lock/application/BrowserTurnLine.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/lock/application/BrowserTurns.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/lock/application/dto/BrowserGivenBack.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/lock/application/dto/HumanCharge.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/presentation/UserBrowserController.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/presentation/UserBrowserDtos.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/action/domain/ControlPlaneActions.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/browserlock/application/BrowserApprovalCards.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/browserlock/application/BrowserGiveBackResumer.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/browserlock/application/BrowserTakenNoticeWriter.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/browserlock/application/ConnectorBrowserHumanCards.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/browserlock/application/ConnectorBrowserTurnHolders.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/ConnectorBrowserTurnHolders.java` | 삭제 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/HandoffButtons.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/HandoffLoginContinuation.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/HandoffLoginTurns.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/WorkTaskCards.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/infra/ConnectorHandoffRepository.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/port/BrowserTakenNotices.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/browser/application/BrowserTurnRequests.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/browser/application/McpBrowserTurnWaitTool.java` | 수정 |
| `backend/core/src/main/resources/application.yml` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/lock/application/BrowserOwnershipTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/lock/application/BrowserTurnsTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/BrowserLoginDriverTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/connector/handoff/application/HandoffButtonsConnectTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/connector/handoff/application/HandoffButtonsLoginTabTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/connector/handoff/application/HandoffLoginTurnsMovedOnTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/McpBrowserTurnWaitToolTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/browser/application/BrowserTurnRequestsTest.java` | 신규 |
| `contracts/control-plane/browser.yaml` | 수정 |
| `web/src/components/chat/use-conversation-handoffs.tsx` | 수정 |
| `web/src/lib/handoff.ts` | 수정 |
| `web/test/unit/handoff.test.ts` | 수정 |
