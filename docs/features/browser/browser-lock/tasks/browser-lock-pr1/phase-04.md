# Phase 04. 승인한 실행도 차례 줄에 서고, 너무 오래 기다린 일은 포기한다

**Execution profile**: standard

## 목표

승인한 실행이 브라우저를 쓰는 모든 호출이 그 전에 승인 열쇠로 차례를 받게 하고, 차례가 아니면 줄에 세웠다가 차례가 오면 같은 길을 다시 부른다. 기다림 상한(10분)을 넘은 일은 브라우저를 쓰지 않고 멈춘다.

**범위 외**: 승인 카드의 글과 단추(PR2).

## 컨텍스트

- 승인 길은 `connector.approval`, `connector.contentdraft`, `connector.action`, `connector.offer`, `connector.handoff` 에 흩어져 있다. 아래 층이 위 층을 부르지 못하므로 기다리는 승인은 `browser.lock` 의 `BrowserQueuedApprovals` 가 "차례가 오면 다시 부를 함수" 로 메모리에 둔다.
- 승인 열쇠는 `action:<공개 번호>`, 상품 카드 결제는 `offer:<공개 번호>` 다. 줄에서 맡아 둔 자리 다음, 기다리는 비서 일보다 앞이다.
- 사람 차지 동안의 승인 단추는 지금처럼 `CONNECTOR_BROWSER_HELD` 다.

**요구사항**: REQ10, REQ11

**근거 문서**: `docs/features/browser/browser-lock/design.md` 의 "기다림과 포기", "승인한 실행의 줄 서기"

## 의도 메모

- 줄의 상태 전이가 아니라 브라우저를 실제로 쓰는 호출 직전에 줄에 선다. 기다림은 그 길의 결정과 전이 앞이다.
- 서버가 다시 뜨면 기다리던 승인은 사라지고 카드는 평범한 승인 대기로 돌아간다(스펙 DECISION21).
- 답 안에서 기다리는 실행은 남은 시간이 1분 아래로 떨어지면 먼저 포기한다. 남은 시간은 실행의 시작 시각과 그 실행 종류의 한도(`hermes.run-timeout`, `hermes.background-run-timeout`, 살펴보기의 `max-duration`)로 계산한다. 구현에서 실행 줄과 설정을 읽어 어느 값인지 확인하고 PR 본문 "결정" 에 적는다.
- 기다리던 승인은 차례가 오면 `BrowserTurnGranted` 를 받은 스레드가 아니라 새 가상 스레드에서 실행한다(지금 `SubtaskScheduler.onBrowserTurnGranted` 와 같다). 실행 직전에 그 승인이 아직 시작할 수 있는지(승인 줄은 `PENDING`, `WAITING`, 상품 카드는 결정 전) 다시 확인하고, 그 길이 쓰는 `CurrentUser` 는 사용자 번호로 다시 만든다.
- 설계는 기다리는 승인을 `connector` 의 `BrowserQueuedApprovals` 에 둔다. 승인 길이 `connector.approval`, `connector.contentdraft` 같은 아래 하위 기능에 흩어져 있어 위 하위 기능을 부를 수 없으므로 `browser.lock` 의 메모리 줄에 "다시 부를 함수" 로 둔다. 이 배치를 `design.md` 의 "책임과 경계" 와 "승인한 실행의 줄 서기" 에 고친다(rule-53).
- `approval_resume` 은 승인 열쇠가 아니라 부른 비서 일의 열쇠로 차례를 받는다. 그 일이 쥔 채로 실행해 자기 열쇠 뒤에 서지 않는다.

## 작업 항목

### 1. 기다림 상한

- `BrowserTurnProperties` 에 `give-up-after`(10분)를 더한다. 줄은 열쇠마다 처음 기다린 시각(`since`)을 둔다.
- `browser_turn_wait` 가 상한이나 남은 시간 1분에서 `gave_up` 을 답하고 줄에서 뺀다. 그 실행의 뒤 호출도 `GAVE_UP` 이다.
- 하위 작업: `SubtaskScheduler` 의 1분 훑기가 `BrowserTurns.keepBlocked` 로 `paused_at` 부터 상한이 지난 `BROWSER_WAIT` 를 포기 목록으로 옮기고 다시 세우지 않는다. `WorkTaskCards` 가 포기한 줄을 `TIMED_OUT` 으로 계산하고 카드 응답의 줄에 `timedOut: "BROWSER"`.

### 2. 승인 줄 서기

- `browser/lock/application/BrowserQueuedApprovals.java`: `enter(userId, key, run, gaveUp)`. 차례면 바로 `run`, 아니면 줄에 세우고 `BrowserTurnGranted` 에서 `run`, 상한이 지나면 `gaveUp`. 결정은 요청 안에서, 실행은 요청 밖에서 하는 길은 `handOff` 로 차례를 쥔 채 실행을 넘긴다.
- 승인 단추(`ConnectorActionService.approve` 의 브라우저 플러그인 실행, `ContentDraftSaveApproval.approve`, `ControlPlaneApprovals` 와 `BrowserPageActRunner` 의 화면 조작), 상품 카드의 결제 결정(`ProductOffers`), 다시 로그인 뒤 주문서 채우기 이어 가기(`CheckoutRelogins`), 결제 확인 읽기(`ConnectorHandoffs` 의 결제 확인), `approval_resume`(`McpApprovalResumeTool`)이 그 길에서 줄에 선다. 호출 자리가 표와 같은지 보는 테스트를 둔다.
- 승인 줄 응답의 `browserQueue` 와 맡긴 일 카드 줄의 `timedOut` 은 계약(`contracts/`)을 먼저 고친다.
- 승인 줄 응답에 `browserQueue {state, ahead}`.
- `ConnectorBrowserTurnHolders`: 승인 열쇠는 `BrowserQueuedApprovals` 가 기다리거나 실행 중이면 `ACTIVE`, 아니면 `GONE`.
- 주인 판정: 가져오기를 막는 승인 실행(`BrowserApprovedRuns`)만 `APPROVED`, 그 밖의 승인 열쇠는 `AGENT`.

### 3. 테스트

- `BrowserQueuedApprovalsTest`: 차례면 바로 실행, 아니면 차례가 올 때 한 번 실행, 상한이 지나면 실행하지 않고 포기 알림, 사람이 가져가도 줄에 남음.
- `McpBrowserTurnWaitToolTest`: 상한과 남은 시간 포기.
- `BrowserApprovalQueueFlowTest`(통합): 다른 일이 쓰는 중에 승인하면 `QUEUED`, 앞 일이 놓으면 기다리던 비서 일보다 먼저 실행, 차례와 실행 사이에 훑기가 놓지 않음, 사람이 쥔 동안 `CONNECTOR_BROWSER_HELD`, 화면 조작 카드도 줄에 섬, 호출 자리가 표와 같음.
- `WorkTaskCardsTest`: 브라우저 대기 시간 지남.

## 검증

```bash
cd backend && ./gradlew :core:test --tests '*BrowserQueuedApprovalsTest' --tests '*McpBrowserTurnWaitToolTest' --tests '*BrowserTurnsTest'
cd backend && ./gradlew :app:test --tests '*BrowserApprovalQueueFlowTest' --tests '*WorkTaskCardsTest' --tests '*BrowserTurnFlowTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/app/src/test/java/com/bifos/assistant/connector/browserlock/BrowserApprovalQueueFlowTest.java` | 신규 |
| `backend/app/src/test/java/com/bifos/assistant/connector/handoff/WorkTaskCardsTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/orchestration/BrowserTurnFlowTest.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/config/BrowserTurnProperties.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/lock/application/BrowserHandovers.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/lock/application/BrowserQueuedApprovals.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/lock/application/BrowserTurnLine.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/lock/application/BrowserTurnSeats.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/lock/application/BrowserTurns.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/lock/application/dto/BrowserQueueView.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/action/application/ConnectorApprovalBrowser.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/action/application/ControlPlaneApprovals.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/action/application/dto/ConnectorActionView.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorActionService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/approval/application/PurchasePaymentExecutions.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/approval/presentation/ConnectorActionDtos.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/browserlock/application/BrowserApprovalCards.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/browserlock/application/BrowserGiveBackResumer.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/browserlock/application/ConnectorBrowserTurnHolders.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/contentdraft/application/ContentDraftSaveApproval.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/CheckoutRelogins.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/WorkTaskCards.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/dto/SubtaskLineView.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/ProductOffers.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpApprovalResumeTool.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/browser/application/BrowserTurnRequests.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/browser/application/McpBrowserTurnWaitTool.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/application/SubtaskScheduler.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/domain/BrowserTurnKeys.java` | 수정 |
| `backend/core/src/main/resources/application.yml` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/lock/application/BrowserOwnershipTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/lock/application/BrowserQueuedApprovalsTest.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/browser/lock/application/BrowserTurnsTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/BrowserLoginDriverTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/connector/ConnectorApprovalBrowserTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/connector/handoff/application/CheckoutReloginsTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/McpBrowserTurnWaitToolTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/application/McpToolCatalogTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/browser/application/BrowserTurnRequestsTest.java` | 수정 |
| `contracts/control-plane/chat.yaml` | 수정 |
| `contracts/control-plane/common.yaml` | 수정 |
| `docs/features/browser/browser-lock/design.md` | 수정 |
| `test/resources/connector-argument-masked-action.json` | 수정 |
