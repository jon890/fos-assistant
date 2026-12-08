# Phase 01. 주인 보기와 아무도 쓰지 않을 때의 보기 전용(서버)

**Execution profile**: standard

## 목표

화면 사건 `owner` 와 `GET /api/v1/browser` 의 `owner` 를 보내고, 주인이 `NONE` 일 때도 원격 입력과 시작 주소를 막는다.

**범위 외**: 웹(phase 3), finish API 와 도구 줄 칸(phase 2).

## 컨텍스트

**요구사항**: REQ1, REQ2

**근거 문서**: `docs/features/browser/browser-lock/spec.md`, `docs/features/browser/browser-lock/design.md` 의 "PR2 화면과 API", "원격 화면의 입력"

- 주인 판정은 `browser/lock/application/BrowserOwnership.java` 와 `BrowserHumanCharge.java` 가 갖는다. 화면 하나의 주인은 `browser/application/BrowserScreenHold.java` 가 보낸다(지금 `hold` 사건).
- 차례 줄의 쥔 열쇠는 `BrowserTurns.holder(userId)` 다. 열쇠 모양은 `orchestration/domain/BrowserTurnKeys.java`(`subtask:`, `turn:`, `action:`, `offer:`).
- 열린 넘기기 카드가 사람 차지를 만드는지는 `connector/browserlock/application/ConnectorBrowserHumanCards.charges` 다.
- 사이트 이름은 `HandoffSiteNames`, 하위 작업 이름 풀기는 `WorkTaskCards` 가 쓰는 길을 따른다.

## 의도 메모

- 일 이름은 `browser` 가 모르는 자료라 새 포트 `browser.lock.application.port.BrowserOwnerLabels` 를 두고 `connector.browserlock` 이 구현한다(설계 DECISION22).
- 이름은 화면 세션이 주인과 쥔 열쇠, 사람 차지 종류가 바뀔 때만 다시 읽는다. `HANDED` 는 카드가 닫혀 다음 카드로 바뀌므로 탭 확인마다 다시 읽는다.
- 옛 `hold` 사건과 `tabs` 의 `agent` 는 한 배포 동안 그대로 보낸다. `tabs.agent` 는 지금처럼 `AGENT`, `APPROVED` 에서만 참이다(옛 웹이 `NONE` 에서 막힌 띠를 그리지 않게).
- 로그와 실행 기록에 이름을 남기지 않는다.

## 작업 항목

### 1. 계약

`contracts/control-plane/browser.yaml` 에 `BrowserOwnerView`(`owner`, `human`, `work{label, conversationId, handoffId}`, `more`)를 두고 `UserBrowserView` 와 화면 SSE 사건 `owner` 에 더한다. 사건 정의 자리는 같은 파일의 `hold` 사건을 따른다. `contracts/changes/browser-lock-pr2.minor.md` 를 더한다. 웹 생성 타입은 `web` 의 계약 생성 스크립트로 다시 만든다.

### 2. `BrowserOwnerLabels` 포트와 `BrowserOwnerView`

`browser/lock/application/port/BrowserOwnerLabels.java`: `Optional<BrowserWork> work(Long userId, String holderKey)`, `Optional<BrowserWork> handed(Long userId, Instant since, Instant humanActiveAt)`(가장 최근 카드와 나머지 수). `browser/lock/application/dto/BrowserOwnerView.java` 와 `BrowserWork.java` 를 둔다. `BrowserOwnership.view(Long userId)` 가 주인, 사람 차지 종류(`HumanCharge.taken()`), 이름을 묶는다.

### 3. `ConnectorBrowserOwnerLabels`

설계의 "띠의 일 이름" 표대로 고른다. 하위 작업 이름, 대화 제목(없으면 에이전트 이름), 먼저 살펴보기, 승인 카드 제목, 부탁 카드의 사이트와 단계. 그 사용자의 행만 읽는다. 열 수 없는 대화는 `conversationId` 를 뺀다.

### 4. 화면 세션과 `GET /browser`

`BrowserScreenHold` 가 `owner` 사건을 바뀌었을 때 보낸다(처음, 탭 확인, `BrowserOwnerChanged`). `BrowserOwner.blocksHuman()` 을 `NONE` 까지 넓히고 시작 주소도 같은 판정을 따른다. `UserBrowserController` 의 상태 응답에 `owner` 를 더한다.

### 5. 테스트

`BrowserScreenSessionTest`(NONE 이면 입력과 시작 주소를 버리고 탭과 크기는 받음, owner 사건), `ConnectorBrowserOwnerLabelsTest`(다른 사용자 이름 없음, 열 수 없는 대화, 부탁 카드 여럿의 more), 컨트롤러 테스트의 `owner`.

## 검증

```bash
cd backend && ./gradlew :app:test --tests '*BrowserScreenSession*' --tests '*BrowserOwnership*' --tests '*BrowserOwnerLabels*' --tests '*UserBrowserController*' --tests '*ContractPaths*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `contracts/control-plane/browser.yaml` | 수정 |
| `contracts/changes/browser-lock-pr2.minor.md` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/lock/application/port/BrowserOwnerLabels.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/lock/application/dto/BrowserOwnerView.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/lock/application/BrowserOwnership.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/lock/application/dto/BrowserOwner.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserScreenHold.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/presentation/UserBrowserController.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/browserlock/application/ConnectorBrowserOwnerLabels.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/browser/lock/application/BrowserOwnershipTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/application/BrowserScreenSessionTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/connector/browserlock/ConnectorBrowserOwnerLabelsTest.java` | 신규 |
