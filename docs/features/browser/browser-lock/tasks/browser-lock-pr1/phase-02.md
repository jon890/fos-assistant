# Phase 02. 브라우저의 주인을 판정하고 비서가 쓰는 동안 사람 입력을 막는다

**Execution profile**: standard

## 목표

사용자마다 브라우저의 주인(비서, 승인한 실행, 사람, 없음)을 답하는 `BrowserOwnership` 을 두고, 원격 화면의 입력과 시작 주소, 중계와 Control Plane 브라우저 도구의 거절을 탭이 아니라 주인으로 판정한다. 열린 브라우저 넘기기 카드도 사람 차지를 만든다.

**범위 외**: 차례 줄의 맡아 둔 자리와 사유(phase 03), 아무도 쓰지 않을 때의 보기 전용(PR2).

## 컨텍스트

- 지금 원격 화면은 탭마다 `BrowserAgentTabs.held` 로 막아 도구 호출 사이에 사람 입력이 들어간다(스펙 2026-12-08 사고).
- 사람 차지는 둘이다. 가져오기(`user_browser.human_held_at`, `BrowserHumanHold`)와 열린 브라우저 넘기기 카드(새 포트 `BrowserHumanCards`, `connector` 구현).
- 비서는 차례 줄(`BrowserTurns`)의 쥔 쪽이 있으면, 승인한 실행은 `BrowserApprovedRuns.running` 이면 주인이다.
- `BrowserScreenSession`(500줄)은 더할 자리가 없어 판정을 `BrowserScreenHold` 가 맡는다.

**요구사항**: REQ1, REQ5

**근거 문서**: `docs/features/browser/browser-lock/spec.md`, `docs/features/browser/browser-lock/design.md` 의 "주인 판정", "원격 화면의 입력", "중계와 비서 도구의 거절"

## 의도 메모

- 사람 차지는 DB 를 읽으므로 `BrowserOwnership` 이 사용자마다 마지막 판정을 메모리에 두고, `BrowserOwnerChanged`, 화면의 탭 확인(2초), 차례 줄 훑기(15초)에서 다시 읽는다. 입력마다 DB 를 읽지 않는다.
- 판정을 읽지 못하면 PR1 은 차례 줄(메모리)만 보고 사람 차지는 거짓으로 본다(지금처럼 입력을 보낸다). 차례 줄이 판정을 읽지 못하면 사람 차지로 보고 차례를 주지 않는 규칙은 phase 03 이 갖는다.
- 카드 로그인 기록(`BrowserLogins`)은 로그인 빈이 브라우저 도구를 거쳐 이 판정을 다시 부르므로 `ObjectProvider` 로 쓸 때 찾는다.
- 로그인 카드의 10분은 카드를 띄운 때나 카드 로그인 진행 기록의 마지막 요청 시각부터 센다. 카드에서 원격 화면을 여는 요청도 그 시각을 갱신한다.
- 10분 풀림(화면을 모두 닫고 `idle-timeout` 뒤)은 없앤다(스펙 DECISION30). 끄기가 실패해 남은 지난 잠금 정리는 그대로 둔다.
- 카드 로그인(`LoginFill`, `LoginElements`, `BrowserLoginDriver`)은 사람의 조작이라 사람 잠금 확인을 뺀다(설계 DECISION18). 저장 로그인 다시 로그인(`BrowserRelogin`)은 사람 차지면 건너뛴다.

## 작업 항목

### 1. `browser.lock` 에 주인 판정을 둔다

- `browser/lock/application/dto/BrowserOwner.java`: `AGENT`, `APPROVED`, `HUMAN`, `NONE`.
- `browser/lock/application/dto/BrowserOwnerChanged.java`: `record BrowserOwnerChanged(Long userId)`.
- `browser/lock/application/port/BrowserHumanCards.java`: `boolean holding(Long userId, Instant since)`. 이번 켜기(`since`) 뒤에 생긴 열린 브라우저 넘기기 카드가 사람 차지를 만드는가.
- `browser/lock/application/BrowserHumanCharge.java`: 사람 차지(가져오기, 카드)와 가져오기를 막는 승인 실행의 판정을 사용자마다 메모리에 둔다(`dto/HumanCharge`). `human` 은 DB 를 읽고 `cached` 는 마지막 판정이다. 사람 차지가 새로 생기면 `BrowserHumanHold.closeRelays`(새 공개 메서드)로 열린 중계 연결을 닫는다. 차례 줄(phase 03)이 이 부품을 쓰고 `BrowserOwnership` 이 차례 줄을 쓰므로, 판정을 둘로 나눠 빈 순환을 막는다.
- `browser/lock/application/BrowserOwnership.java`: `owner(userId)`, `refreshed(userId)`, `human(userId)`, 정적 `view(owner)`(화면 `hold` 사건 본문 `{human, approved}`), `humanInput(userId)`. `BrowserOwnerChanged` 를 듣고 다시 읽는다.
- `BrowserTurns.holder(userId)`: 쥔 쪽 열쇠(없으면 빈 값)를 답한다.

### 2. 화면의 입력과 사건을 주인으로 판정한다

- `BrowserScreenHold`: `BrowserOwnership` 을 받아 `blocksInput()`(주인이 `AGENT` 나 `APPROVED`)과 `send` 를 판정한다.
- `BrowserScreenSession.input`: 막는 입력 종류에서 `hold.blocksInput()` 이거나 `agentTabs.held` 면 버린다.
- `BrowserScreenSession.start`: 시작 주소는 막히면 주소로 가지 않고 첫 탭에 붙기만 한다. "첫 탭이 쥔 탭이면 새 탭" 은 없앤다.
- `tabs` 사건의 `agent` 는 주인이 `AGENT` 나 `APPROVED` 면 모든 탭에 참이다.
- `BrowserScreens` 가 세션을 만들 때 `BrowserOwnership` 을 넘긴다.

### 3. 거절 판정을 사람 차지로 바꾼다

`BrowserGateway`, `BrowserTabControl`, `BrowserPageActs`, `BrowserHtmlRead`, `UserBrowserRevival`, `BrowserRelogin`, `ConnectorApprovalBrowser` 의 `holds.held` 를 `BrowserOwnership.human` 으로 바꾼다. `LoginFill`, `LoginElements`, `BrowserLoginDriver` 의 사람 잠금 확인을 뺀다. `BrowserHumanHold.takeOver`, `giveBack`, `release` 는 `BrowserOwnerChanged` 를 낸다.

### 4. 10분 풀림을 없앤다

`UserBrowserSweeper.releaseStaleHolds` 는 지난 켜기의 남은 잠금만 푼다.

### 5. `connector.browserlock` 에 사람 차지 카드 읽기를 둔다

- `SubFeatureOrder.ORDER` 의 `connector` 끝에 `browserlock` 을 더하고 ADR-20261015 / package-layout 의 "하위 기능" 표에 책임을 적는다.
- `connector/browserlock/application/ConnectorBrowserHumanCards.java`: 대화가 있고 `since` 뒤에 생긴 열린 넘기기 가운데 단계가 `HUMAN_BROWSER`, `CONNECTION` 이 아닌 것. `LOGIN` 은 `BrowserLogins` 의 마지막 요청 시각(없으면 카드를 띄운 때)부터 10분 안만.
- 넘기기 변경 사건(`ConnectorActionChanged`)을 듣고 `BrowserOwnerChanged` 를 낸다.
- `ConnectorHandoffRepository.findOpenHandoffsSince` 를 더한다(`ConnectorActionRepository` 는 파일 길이 상한이다).
- 하위 기능 순서의 얼린 위반 넷은 메시지에 순서 목록이 들어 있어 `browserlock` 을 더하면 글이 바뀐다. 같은 넷을 새 글로 다시 얼린다(`backend/docs/code-architecture.md` 의 "새 위반을 받아들이거나 다시 얼린다").

### 6. 테스트

- `BrowserOwnershipTest`(단위): 가져오기면 `HUMAN`, 카드면 `HUMAN`, 승인 실행이면 `APPROVED`, 차례를 쥔 쪽이 있으면 `AGENT`, 그 밖은 `NONE`. 사람 차지가 새로 생기면 중계를 닫는다.
- `BrowserScreenSessionTest`: 주인이 `AGENT` 면 비서가 쓰지 않는 탭의 누르기와 글자도 버린다, `NONE` 이면 보낸다, 시작 주소가 막히면 이동하지 않는다, `tabs` 의 `agent` 가 모든 탭에 참.
- `ConnectorBrowserHumanCardsTest`(통합): 켠 뒤의 결제 카드는 사람 차지, `HUMAN_BROWSER` 와 켜기 전 카드는 아님, 로그인 카드는 10분이 지나면 아님.

## 검증

```bash
cd backend && ./gradlew :core:test --tests '*BrowserOwnershipTest' --tests '*BrowserScreenSession*' --tests '*BrowserGatewayTest' --tests '*LoginFillTest' --tests '*LoginElementsTest' --tests '*BrowserLoginDriverTest' --tests '*BrowserTabControlTest' --tests '*BrowserPageActsTest' --tests '*BrowserHtmlReadTest' --tests '*BrowserReloginTest' --tests '*ProviderLoginsTest' --tests '*ConnectorApprovalBrowserTest'
cd backend && ./gradlew :app:test --tests '*ConnectorBrowserHumanCardsTest' --tests '*BrowserHumanHoldTest' --tests '*BrowserScreensTest' --tests '*UserBrowserRevivalTest' --tests '*UserBrowserServiceTest' --tests '*UserBrowserSweeper*' --tests '*UserBrowserControllerTest' --tests '*UserBrowserScreenControllerTest' --tests '*ArchitectureRulesTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/app/config/archunit/store/ffe253aa-6883-4964-ad70-f23d5ccb9164` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/architecture/SubFeatureOrder.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/browser/application/BrowserHumanHoldTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/browser/application/BrowserScreensTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/browser/application/TestBrowserOwners.java` | 신규 |
| `backend/app/src/test/java/com/bifos/assistant/browser/application/UserBrowserRevivalTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/browser/application/UserBrowserServiceTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/browser/application/UserBrowserSweeperHoldTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/browser/application/UserBrowserSweeperTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/browser/presentation/UserBrowserControllerTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/browser/presentation/UserBrowserScreenControllerTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/connector/browserlock/ConnectorBrowserHumanCardsTest.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserGateway.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserHtmlRead.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserHumanHold.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserPageActs.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserScreenHold.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserScreenSession.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserScreens.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserTabControl.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/UserBrowserRevival.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/UserBrowserSweeper.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/lock/application/BrowserHumanCharge.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/lock/application/BrowserOwnership.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/lock/application/BrowserTurns.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/lock/application/dto/BrowserOwner.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/lock/application/dto/BrowserOwnerChanged.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/lock/application/dto/HumanCharge.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/lock/application/port/BrowserHumanCards.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/BrowserLoginDriver.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/BrowserLogins.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/BrowserRelogin.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginElements.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginFill.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/action/application/ConnectorApprovalBrowser.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/browserlock/application/ConnectorBrowserHumanCards.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/infra/ConnectorHandoffRepository.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/application/BrowserGatewayTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/application/BrowserHtmlReadTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/application/BrowserPageActsTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/application/BrowserScreenSessionAgentTabTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/application/BrowserScreenSessionTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/application/BrowserTabControlTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/lock/application/BrowserOwnershipTest.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/BrowserLoginDriverTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/BrowserReloginTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/JudgeDoubles.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginElementsTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginFillTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/ProviderLoginsTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/connector/ConnectorApprovalBrowserTest.java` | 수정 |
| `backend/docs/adr/ADR-20261015-package-layout.md` | 수정 |
