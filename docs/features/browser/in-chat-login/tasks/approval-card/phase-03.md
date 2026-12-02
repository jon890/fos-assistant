# Phase 03. 카드 단추 누르기와 다시 요청 API

**Execution profile**: standard

## 목표

`POST .../login/action` 으로 사람이 카드에서 누른 승인 패널 단추만, 카드가 보인 같은 문서에서 누른다. `POST .../login/retry` 로 시간이 지난 승인을 다시 요청한다. 저장값 넣기 반복을 `SavedLoginFill` 로 옮겨 다시 요청이 시도 상한에 세지 않고 쓴다.

**범위 외**: 웹 단추와 라우트(phase 04).

## 컨텍스트

**요구사항**: REQ18, REQ19

**근거 문서**: `docs/features/browser/in-chat-login/design.md` 의 "PR6 카드 단추와 누르기", "PR6 다시 요청", 설계 DECISION24, DECISION25, 스펙 DECISION54, DECISION58, DECISION62.

- 카드 API 의 입구는 `connector.handoff.application.HandoffLogins`(주인과 열린 `LOGIN` 넘기기 확인, `ReloginGate.enterCard`)와 `ConnectorHandoffController` 의 `/login`, `/login/screen`, `/login/done` 이다. 같은 모양으로 더한다.
- 저장값 넣기는 지금 `BrowserRelogin.fillAll` 과 `drive` 의 결과 기록이다. `BrowserRelogin` 이 이미 `BrowserLogins` 를 주입받으므로 `BrowserLogins` 쪽에서 `BrowserRelogin` 을 부르면 생성자 주입이 돈다. 그래서 넣기와 기록을 새 `SavedLoginFill` 로 옮기고 둘 다 그것을 부른다.
- `BrowserLogins` 는 500줄 상한 안에 있어야 한다(phase 01 뒤 490줄 안팎). 누르기와 다시 요청의 본문과 잠금 기다리기는 새 `LoginApprovals` 에 두고, `BrowserLogins` 에는 주인의 기록을 꺼내는 package-private 접근자(`Optional<LoginEntry> entry(Long userId, UUID key)`)만 더한다. `LoginApprovals` 가 `BrowserLogins` 를 부르고 그 반대는 없다.

## 의도 메모

- 서버가 저절로 누르는 길은 만들지 않는다. 다시 보내는 단추도 사람이 "다시 요청" 을 눌렀을 때만 누른다.
- 누르기 직전 확인(사람 잠금, 지키는 로그인 탭, 같은 `timeOrigin`, 승인 화면 조건, 같은 `n` 과 글의 패널 단추, 맨 위 요소)이 하나라도 어긋나면 누르지 않고 새로 읽은 상태를 돌려준다(설계 DECISION24).
- 다시 요청의 저장값 넣기는 `markAttempt` 를 부르지 않는다(스펙 DECISION58). 기록(`USED`, `FAILED`, `BLOCKED`)은 지금처럼 남긴다. 막음 알림은 내지 않는다(카드가 쥔 로그인 탭의 로그인 화면이라 일과 상관없는 꺼내기가 아니다).

## 작업 항목

### 1. `SavedLoginFill` 신규와 `BrowserRelogin` 옮기기

`browser.login.application.SavedLoginFill`(@Service, 주입 `SavedLogins`, `BrowserLoginDriver`, `BrowserSiteBlocks`).

- `Judged fillAll(Long userId, LoginTab tab, String site)`: `BrowserRelogin.fillAll` 을 그대로 옮긴다.
- `void record(Long userId, String site, SavedLoginEvent kind, SavedLoginReason reason)`: `BrowserRelogin.record` 를 옮긴다.
- `SavedLoginReason result(Long userId, String site, Judged last)`: `drive` 의 끝 기록(`DONE` 이면 `USED`, 아니면 `NEEDS_HUMAN`, `WRONG_PASSWORD`, `WRONG_UNSURE` 의 `FAILED`)을 옮겨 기록하고 까닭(DONE 이면 null)을 돌려준다.
- `Optional<Judged> card(Long userId, LoginTab tab, String site, LoginForm form, LoginStep step)`: 확인 1(`savedLogins.available()`), 2(`savedLogins.target(userId, site)`), 5(`https`, `form.host()` 가 저장한 `loginHost`, 로그인을 막는 사이트 아님, 단계가 `CREDENTIALS` 나 `USERNAME`)를 본다. 1, 2 가 아니면 빈 값. 5 가 어긋나면 `BLOCKED`(`site_blocked` 나 `not_login_page`)를 기록하고 빈 값. 지나면 `fillAll` 뒤 `result` 로 기록하고 그 판정을 돌려준다. `markAttempt` 와 `ReloginGate` 는 부르지 않는다.
- `BrowserRelogin` 은 생성자에 `SavedLoginFill` 을 받아 `drive` 가 `fill.fillAll`, `fill.result`, `fill.record` 를 부른다. 동작은 같다.

### 2. `BrowserLoginScreen.press` 와 `BrowserLoginDriver` 도우미

- `LoginScreenScript.pressed(JsonNode)`: `press` 식의 답을 `ApprovalScreen` 과 `ok`, 좌표로 읽는다(작은 package-private record 를 그 클래스 안에 둔다. rule-25 는 서비스와 infra 의 중첩 타입만 막는다).
- `boolean press(Long userId, LoginTab tab, double origin, ApprovalScreen.Button button, boolean seen)`: 사람 잠금이면 `BROWSER_HUMAN_HELD`. `loginHold.guarded(userId)` 에 탭이 없으면 거짓. 로그인 탭을 에이전트가 쥔 탭으로 둔 채(`BrowserLoginDriver` 에 `fill` 이 쓰는 잡기를 package-private `agentHold(userId, tab)` 로 빼서 함께 쓴다) `press` 식을 돌려, 답의 `timeOrigin == origin`, `approval(seen)`, 같은 `n` 과 글의 단추, `ok` 가 모두 맞을 때만 그 좌표에 `Input.dispatchMouseEvent` 의 `mousePressed`, `mouseReleased` 를 보내고 참.
- `BrowserLoginDriver.settle(Long userId, LoginTab tab, LoginForm.Progress progress)`: `onTab` 으로 지금 `await(connection, progress, Double.NaN)` 를 돌린다. 읽지 못하면 `UNKNOWN`.
- `BrowserLoginDriver.reopen(Long userId, LoginTab tab)`: `tab.startUrl()` 이 있으면 지금 `load` 로 캐시와 서비스 워커를 거치지 않고 다시 연다. 실패하면 빈 값.

### 3. `BrowserLogins` 도우미와 `LoginApprovals` 의 잠금

- `BrowserLogins.entry(Long userId, UUID key)`: 주인의 기록이 없으면 빈 값. `finish` 를 package-private 으로 연다.
- `LoginApprovals.waitLocked`: 기록의 잠금을 3초까지 기다리고 못 잡으면 `BROWSER_LOGIN_BUSY`. 잡은 뒤 `entry.ended` 면 잠금을 풀고 `CONVERSATION_NOT_FOUND`(카드 닫기가 기록을 빼고 `ended` 를 둔다). 부르는 쪽이 잠금을 푼다. 잡으면 `touchedAt = clock.instant()`.

### 4. `LoginApprovals` 신규 (@Service)

주입: `BrowserLogins`, `BrowserLoginScreen`, `BrowserLoginDriver`, `SavedLoginFill`, `Clock`. 상수 `RETRY_GAP = 10초`.

- `LoginCardState action(Long userId, UUID key, String stuckTab, String actionId)`: 기록이 없으면 `logins.view(...)`. 잠근 기록을 `touch` 하고, 끝났거나 단계가 `SETTLED` 가 아니거나 `actions` 에 그 번호가 없으면 누르지 않고 `state`. 있으면 `pressAndSettle`.
- `pressAndSettle(entry, button)`: `screen.press` 가 거짓이면 `entry.show(tab, screen.read(...))` 로 다시 읽은 상태. 참이면 `driver.settle(userId, entry.tab, entry.progress)` 의 단계로 `view` 와 같은 규칙(DONE 이면 `finish`, `UNKNOWN` 이면 `SETTLED` 유지, `timedOutBack` 이면 `expiredBack`)을 따르고 `SETTLED` 면 다시 읽어 `show`, 아니면 `forgetApproval`. 새 비밀번호 표시를 `newPassword` 에 더한다.
- `LoginCardState retry(Long userId, UUID key, String stuckTab)`: 기록이 없으면 `view`. `touch`. 끝났거나 `SETTLED` 가 아니거나 앞 다시 요청이 10초 안이면 `state`. 아니면 `retriedAt` 을 정하고
  1. `expiredBack` 이 아니고 다시 읽은 화면이 승인 화면이며 `resend` 단추가 있으면 그 단추로 `pressAndSettle`.
  2. 없으면 `FRESH` 진행으로 판정해 카드 칸이 보이는지 보고, 안 보이면 `driver.reopen`. 진행을 `driver.progress(userId, loginHost, empty, 0, Set.of())` 로 되돌리고 `approvalSeen`, `expiredBack`, 승인 칸을 지운 뒤 다시 판정한다.
  `reopen` 이 빈 값이면(브라우저가 꺼졌거나 열지 못함) 진행을 되돌리지 않고 `state` 를 돌려준다.
  3. 단계가 `CREDENTIALS` 나 `USERNAME` 이면 `fill.card(...)` 가 넣은 판정이 있으면 그것으로 바꾼다. 그 판정으로 단계와 진행을 정하고 `DONE` 이면 `finish`, `SETTLED` 면 다시 읽어 `show`. 칸이 남으면 `state(entry, form)` 가 칸을 돌려준다.

### 5. `HandoffLogins` 와 `ConnectorHandoffController`

- `HandoffLogins.action(user, conversationId, handoffId, actionId)`, `retry(user, conversationId, handoffId)`: `open` 으로 확인하고 `gate.enterCard` 를 못 잡으면 `BROWSER_LOGIN_BUSY`, `LoginApprovals` 를 부르고 `leaveCard`. 다시 로그인 중(`relogins.running`)이면 지금 상태(`view`)를 돌려준다.
- 새 dto `connector.handoff.application.dto.LoginActionRequest(String action)` 와 `boolean valid()`(`^[0-9a-f]{8,64}$`).
- `POST /api/v1/chat/conversations/{c}/handoffs/{h}/login/action`(본문 `LoginActionRequest`, 없거나 맞지 않으면 `VALIDATION_FAILED`)와 `POST .../login/retry`(본문 없음).

### 6. 테스트

- `backend/src/test/java/com/bifos/assistant/browser/login/application/LoginApprovalsTest.java` 신규(운전기, 화면, 넣기 대역, 시계 대역): 모르는 번호, `SETTLED` 가 아님, 남의 넘기기는 누르지 않음. 누르기가 거짓이면 새로 읽은 상태. 누른 뒤 `CODE` 면 인증번호 칸. 다시 요청은 `resend` 단추가 있으면 그것만 누르고 `reopen` 을 부르지 않음. 없으면 `reopen` 뒤 진행이 처음 상태이고 `fill.card` 를 부르며, 저장값이 없으면 칸. 10초 안의 두 번째 요청은 아무것도 부르지 않음. 시간이 지나 로그인 칸이 이미 보이면 `reopen` 을 부르지 않음. 다시 요청 뒤 정말 틀린 비밀번호는 시간 지남이 아니라 `WRONG` 이다(`approvalSeen` 이 지워짐). 다른 요청이 잠금을 쥐면 3초 뒤 `BROWSER_LOGIN_BUSY`. 다시 요청 뒤 첫 요청부터 10분이 지나도 마지막 요청부터 10분 전에는 로그인 탭을 닫지 않음.
- `backend/src/test/java/com/bifos/assistant/browser/login/application/BrowserLoginScreenTest.java` 신규(`FakeCdp`): `timeOrigin` 이 다르거나, 글이 다르거나, 승인 화면이 아니거나, `ok` 가 거짓(덮인 단추)이거나, 지키지 않는 탭이면 `Input.dispatchMouseEvent` 를 보내지 않음. 모두 맞으면 그 좌표로 두 번 보냄. 사람 잠금이면 `BROWSER_HUMAN_HELD`.
- `backend/src/test/java/com/bifos/assistant/browser/login/application/SavedLoginFillTest.java` 신규: `card` 가 `markAttempt` 를 부르지 않고 `DONE` 에 `USED` 를 기록함. 다른 로그인 호스트면 넣지 않고 `BLOCKED` 기록. 저장값이 없으면 빈 값.
- `backend/src/test/java/com/bifos/assistant/browser/login/application/BrowserReloginTest.java` 수정: 생성자에 실제 `SavedLoginFill` 을 넣어 기존 사례가 그대로 지난다.
- `backend/src/test/java/com/bifos/assistant/connector/handoff/presentation/ConnectorHandoffLoginControllerTest.java` 신규: `login/action` 의 본문이 없거나 번호 모양이 다르면 `VALIDATION_FAILED` 이고 `HandoffLogins` 를 부르지 않는다. 사용자 경로의 HTTP 테스트가 따로 없어 컨트롤러를 대역으로 직접 부른다. 전체 컨텍스트가 새 빈의 생성자 주입으로 뜨는지는 `ConnectorHandoffEndpointTest` 가 본다.
- `backend/src/test/java/com/bifos/assistant/connector/handoff/application/HandoffLoginsTest.java` 수정: 생성자 인자, 남의 넘기기는 `CONVERSATION_NOT_FOUND`, 다시 로그인 중 카드 자리를 못 잡으면 `BROWSER_LOGIN_BUSY`.

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests '*LoginApprovalsTest' --tests '*BrowserLoginScreenTest' --tests '*SavedLoginFillTest' --tests '*BrowserReloginTest' --tests '*BrowserLoginsTest' --tests '*BrowserLoginDriverTest' --tests '*HandoffLoginsTest' --tests '*HandoffReloginsTest' --tests '*CheckoutReloginsTest' --tests '*ConnectorHandoffEndpointTest' --tests '*ConnectorHandoffLoginControllerTest' --tests '*BrowserLoginRequesterTest' --tests '*LeftLoginTabSweepTest' --tests '*ArchitectureRules*'
cd backend && ./gradlew checkstyleMain checkstyleTest spotlessCheck
node scripts/checks/check-file-length.mjs
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/browser/login/application/SavedLoginFill.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/LoginApprovals.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/BrowserRelogin.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/BrowserLoginScreen.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/LoginScreenScript.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/BrowserLoginDriver.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/BrowserLogins.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/LoginEntry.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/HandoffLogins.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/dto/LoginActionRequest.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/presentation/ConnectorHandoffController.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/browser/login/application/LoginApprovalsTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/browser/login/application/BrowserLoginScreenTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/browser/login/application/SavedLoginFillTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/browser/login/application/BrowserReloginTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/handoff/application/HandoffLoginsTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/handoff/presentation/ConnectorHandoffLoginControllerTest.java` | 신규 |
