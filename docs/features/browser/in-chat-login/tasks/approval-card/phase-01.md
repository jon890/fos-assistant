# Phase 01. 승인 화면을 읽어 카드 응답의 approval 로 돌려준다

**Execution profile**: standard

## 목표

카드 `GET` 이 진행 기록의 단계가 `SETTLED` 일 때만 로그인 탭에서 새 고정 식 `login-screen.js` 를 돌려, 승인 화면이면 안내 글, 남은 초, 승인 패널 단추를 `approval` 로 돌려준다. 진행 기록 수명을 값과 탭으로 나눈다.

**범위 외**: 단추 누르기와 다시 요청(phase 03), 웹 카드(phase 02, 04).

## 컨텍스트

**요구사항**: REQ18

**근거 문서**: `docs/features/browser/in-chat-login/spec.md` 의 REQ18, DECISION52, DECISION53, DECISION62, `docs/features/browser/in-chat-login/design.md` 의 "PR6 승인 화면 읽기", 설계 DECISION23, DECISION25.

- 판정 식 `backend/src/main/resources/browser/login-form.js` 와 그 해석 `LoginFormScript` 가 같은 모양의 선례다. 새 식도 `Page.createIsolatedWorld` 의 격리 공간에서 `Runtime.evaluate` 로 돈다.
- `BrowserLogins`(478줄)와 `BrowserLoginDriver`(459줄)는 Java 파일 길이 상한 500줄에 가깝다. 새 일은 새 클래스에 두고 두 파일에는 짧은 연결만 더한다.
- `BrowserLogins.view` 가 진행 기록이 있을 때 `driver.judge` 로 단계를 정한다. 승인 읽기는 그 뒤 `entry.step == SETTLED` 일 때만 부른다. 진행 기록이 없는 멈춘 탭(`fresh`), 에이전트 도구 읽기(`LoginPages`), 다시 로그인(`BrowserRelogin`)은 부르지 않는다.

## 의도 메모

- `login-form.js` 에 승인 읽기를 더하지 않는다. 그 식은 에이전트 도구의 로그인 신호에도 쓰여 화면 글이 섞이면 안 된다(설계 DECISION23).
- 안내 글은 카드 응답에만 둔다. 진행 기록에는 단추 글만 두고, 로그에는 사이트와 찾은 개수만 남긴다.
- 단추 번호(`n`)는 보이는지와 상관없이 문서 안 누를 수 있는 요소 전체의 차례로 매겨, 같은 문서에서 다른 요소가 숨거나 나타나도 다시 읽은 번호가 같다. 화면 조건의 `clickables` 는 보이는 것만 센다. 카드에 나가는 `id` 는 (탭, `timeOrigin`, `n`, 글)과 진행 기록마다 만든 임의 값을 `Sha256.hex16` 으로 줄인 값이다(rule-20).
- 시간 지나 로그인 화면으로 돌아온 때(`approvalSeen` 이고 판정이 `CREDENTIALS`, `USERNAME`, `WRONG`)는 단계를 `SETTLED` 로 두고 `approval` 을 `{expired: true}` 로만 돌려준다. 저장한 줄은 건드리지 않는다.
- 크기: 이 phase 와 phase 02 가 설계의 PR6a(읽기와 표시) 몫이다. phase 02 커밋 뒤 `node scripts/pr/pr-size.mjs` 의 운영 코드 수와 phase 03, 04 추정을 더해 1500줄을 넘으면 phase 03, 04 를 `deferred` 로 옮겨 PR6b 로 나눈다.

## 작업 항목

### 1. `backend/src/main/resources/browser/login-screen.js` 신규

`login-form.js` 처럼 `((command) => {...})(__COMMAND__)` 모양이다. 머리 주석에 설계 절을 적는다. 명령은 `approval` 과 `press`(phase 03 에서 쓴다, 이 phase 에서 함께 만든다) 둘이다. 칸 값과 화면 전체 글은 돌려주지 않는다.

- 누를 수 있는 요소: `button, a[href], input[type=button], input[type=submit], [role=button], [role=link]` 가운데 보이는 것(`login-form.js` 의 `visible` 과 같은 규칙). `n` 은 보이는지와 상관없이 같은 선택자로 고른 전체 목록의 문서 차례다. `header`, `nav`, `footer` 안의 요소는 승인 패널 단추가 되지 않는다. 최상위 문서만 본다(다른 출처 끼워진 화면은 자연히 빠진다).
- 글 덩어리: 직접 글 노드를 가진 보이는 요소의 `innerText`(공백 접기, 300자까지). 누를 수 있는 요소 안의 글은 안내 후보에서 뺀다.
- 승인 안내: 덩어리를 문장(`. ! ? 。` 와 줄바꿈)으로 나눠, 승인 낱말(승인, 인증, 확인, approve, verify, confirm)과 기기 낱말(휴대폰, 휴대전화, 스마트폰, 앱, 알림, 메시지, 기기, phone, app, device, notification)이 함께 있는 문장. 최대 3개, 100자까지, 중복 제거.
- 남은 시간: 자기 글이 `m:ss`/`mm:ss` 뿐인 요소, 또는 "남은 시간", "유효 시간", remaining 이 든 덩어리(또는 그 부모 덩어리)의 "N분 N초", "N초", `m:ss`. 초로 바꾸고 1800 초를 넘으면 버린다.
- 시간 지남: "시간이 지났", "시간이 초과", "만료되었", "요청이 만료", expired, timed out.
- 승인 패널: 첫 안내 문장의 요소나 남은 시간 요소에서 위로 올라가며 누를 수 있는 요소를 하나 이상 품은 가장 가까운 조상. 그 안의 누를 수 있는 요소가 8개를 넘으면 패널 없음.
- 단추: 패널 안 요소. 글(`innerText`, 없으면 `aria-label`, `value`)이 없거나, `a[href]` 의 호스트가 `location.host` 와 다르면 뺀다. 최대 4개, 글 30자까지. 글이 "다시", "재전송", "재발송", "재요청", resend, send again, try again 을 담으면 `resend: true`.
- `page`: 보이는 누를 수 있는 요소 수(`clickables`), 보이는 `textarea`, `[contenteditable]`(false 제외), `input[type=file]` 유무(`writing`), 보이는 읽기 전용 아닌 글자 칸 유무(`textInput`, `login-form.js` 의 `TEXT_TYPES`).
- `approval` 답: `{top, timeOrigin, guide, remaining (없으면 null), expired, buttons: [{n, label, resend}], clickables, writing, textInput}`.
- `press` 명령 `{op: "press", n, label}`: 같은 읽기를 다시 한 뒤 `buttons` 에 같은 `n` 과 같은 `label` 이 있을 때만 그 요소를 `scrollIntoView({block: "center"})` 하고 가운데 좌표의 `document.elementFromPoint` 가 그 요소이거나 그 안의 요소면 `{...답, ok: true, x, y}`, 아니면 `{...답, ok: false}`.

### 2. `browser.login.domain.ApprovalScreen` 신규

`record ApprovalScreen(double timeOrigin, List<String> guide, Integer remaining, boolean expired, List<Button> buttons, int clickables, boolean writing, boolean textInput)` 와 `record Button(int n, String label, boolean resend)`. 상수 `MAX_CLICKABLES = 40`(측정해 보지 않은 첫 값, 설계 DECISION23).

- `boolean small()`: `clickables <= 40 && !writing && !textInput`.
- `boolean approval(boolean seen)`: `small() && (remaining != null || !guide.isEmpty() || (seen && expired))`.
- `Optional<Button> button(int n, String label)`.

### 3. `browser.login.application.LoginScreenScript` 신규

`LoginFormScript` 와 같은 모양의 package-private 유틸이다. `/browser/login-screen.js` 를 읽어 `APPROVAL`(명령 `{"op":"approval"}`)과 `press(int n, String label)` 식을 만든다. `parse(JsonNode)` 는 `LoginFormScript.value` 처럼 예외 답을 버리고 `top` 이 거짓이거나 모양이 다르면 `IllegalStateException`(메시지에 페이지 글 없음)이다. 서버에서도 안내 3개 100자, 단추 4개 30자로 다시 자르고 `remaining` 이 0~1800 정수가 아니면 null 이다. `press(int n, String label)` 식의 답을 읽는 일은 phase 03 이 더한다.

### 4. `browser.login.application.BrowserLoginScreen` 신규 (@Service)

승인 읽기의 CDP 를 맡는다. 주입: `BrowserLoginDriver`, `BrowserHumanHold`, `BrowserLoginHold`.

- `Optional<ApprovalScreen> read(Long userId, String tab)`: 사람 잠금이면 `BROWSER_HUMAN_HELD`. `driver.onTab` 으로 붙어 격리 공간에서 `LoginScreenScript.APPROVAL` 을 돌려 해석한다. 읽지 못하면 빈 값.
- `BrowserLoginDriver` 에서 `onTab`, `isolatedContext`, `evaluate` 를 package-private 으로 연다(본문은 그대로).

### 5. `LoginTab.startUrl` 과 `LoginCardState.approval`

- `LoginTab(String tab, String loginHost, BrowserUsageHandle release, String startUrl)` 로 넓히고 3인자 생성자(`startUrl` null)를 둔다. `BrowserLoginDriver.open` 이 멈춘 탭에서 읽은 주소를 넣는다.
- 새 dto `LoginApproval(List<String> guide, Integer remaining, boolean expired, List<Action> actions)` 와 `record Action(String id, String label, boolean resend)`. `LoginApproval.expiredOnly()` 정적 생성자.
- `LoginCardState` 에 마지막 칸 `LoginApproval approval` 을 더하고 6인자 생성자(approval null)를 둔다. 기존 호출부는 바꾸지 않는다.

### 6. `LoginEntry` 와 `BrowserLogins` 연결

- `LoginEntry` 필드: `volatile Instant touchedAt`(만들 때 `createdAt`, 점검이 잠금 없이 읽는다), `volatile Instant valuesAt`, `boolean approvalSeen`, `boolean expiredBack`, `double approvalOrigin`, `Map<String, ApprovalScreen.Button> actions`, `String salt`(`SecureRandom` 16바이트의 16진수 글). 메서드:
  - `boolean timedOutBack(LoginStep judged)`: `approvalSeen && step == SETTLED && judged ∈ {CREDENTIALS, USERNAME, WRONG}`.
  - `LoginApproval show(String tab, Optional<ApprovalScreen> read)`: `actions` 를 비운 뒤, `expiredBack` 이면 `expiredOnly` 를, 승인 화면이면 `approvalSeen = true` 로 두고 `approvalOrigin` 과 `actions`(id → 단추)를 채워 만든 `LoginApproval` 을, 아니면 null 을 돌려준다. 안내 글이 든 `LoginApproval` 은 기록에 두지 않고 응답에만 넣는다(설계 "PR6 승인 화면 읽기" 의 '진행 기록에는 단추 글만').
  - `void forgetApproval()`: 위 승인 칸을 모두 비운다.
- `BrowserLogins` 생성자에 `BrowserLoginScreen` 을 더한다. `view` 의 단계 바꾸기를 package-private `LoginApproval settle(entry, judged)` 로 옮긴다. 판정마다 `expiredBack = entry.timedOutBack(judged.step())` 로 다시 정해, 로그인 칸이 사라지고 다른 화면이 뜨면 시간 지남을 지운다. 시간 지남이 아니면 지금 규칙대로 단계를 바꾸고, `SETTLED` 면 `entry.show(tab, expiredBack ? empty : screen.read(...))` 를 돌려주고 아니면 `forgetApproval()` 뒤 null. `state(entry, form, approval)` 가 그 값을 응답에 넣는다. 다시 읽지 않는 응답의 `state(entry, form)` 은 `expiredBack` 이면 `expiredOnly`, 아니면 null 이다.
- `submitLocked` 에서 값을 받으면 `valuesAt` 을 정하고 `forgetApproval()`, `approvalSeen = false`, `expiredBack = false` 로 둔다. `capture` 는 `valuesAt` 이 없으면 정한다.
- `end(done)` 의 승인 완료 저장 조건에 `!entry.expiredBack` 을 더한다.
- 수명(설계 DECISION25): `expire` 는 `touchedAt` 이 10분 지난 기록을 닫고, `valuesAt` 이 10분 지난 기록은 잠금을 잡을 수 있을 때 `entry.wipe()` 하고 `valuesAt = null` 로 둔다. `submit` 이 `touchedAt` 을 바꾼다. `closed` 정리는 지금 그대로.
- 500줄을 넘지 않게 `submit` 의 잠금 잡기를 `lockedLoginEntry` 로 합친다(같은 동작: 닫힌 넘기기면 `CONVERSATION_NOT_FOUND`, 다른 사용자나 잡힌 잠금이면 `BROWSER_LOGIN_BUSY`).

### 7. 테스트

- `backend/src/test/java/com/bifos/assistant/browser/login/application/LoginScreenScriptTest.java` 신규: 로그인 뒤 같은 주소 화면의 답(안내 있음, `writing` 참, `clickables` 41)은 해석 뒤 `approval` 이 거짓이다. 화면 조건 칸이 빠진 답은 작은 화면이 아니다. 안내 3개 100자, 단추 4개 30자로 자르고 `remaining` 1801, -1, 1.5, 글은 null 이다. `top` 이 거짓이거나 식 예외면 페이지 글 없는 `IllegalStateException` 이다.
- `backend/src/test/java/com/bifos/assistant/browser/login/ApprovalScreenTest.java` 신규: 남은 시간만, 안내만, 둘 다 없음, 시간 지남만(`seen` 참과 거짓), 글쓰기 칸, 글자 칸, 누를 수 있는 요소 41개.
- `backend/src/test/java/com/bifos/assistant/browser/login/application/BrowserLoginsTest.java` 수정: 생성자에 `BrowserLoginScreen` 대역. `SETTLED` 일 때만 `screen.read` 를 부르고 `approval` 이 응답에 있다. 승인 화면이 아니면 `approval` 이 null 이다. 같은 문서의 같은 단추는 두 번 읽어도 같은 `id` 다. 승인 화면을 본 뒤 판정이 `WRONG` 이면 단계 `SETTLED`, `approval.expired` 참이고, 그 상태에서 `end(key, true)` 는 `saved.save` 를 부르지 않는다. 그 뒤 새 승인 화면이 뜨면 시간 지남이 지워진다. 합성 안내 글이 `LogCapture` 의 로그에 없다. 값은 받은 지 10분에 지워지고 로그인 탭은 마지막 요청 뒤 10분까지 닫히지 않는다(시계 대역).
- `web/test/browser/login-screen-script.spec.ts` 신규(서버 없음, 실제 Chromium, `web/test/browser/playwright.pure.config.ts` 의 `PURE_SPECS` 에 더한다): `4:59`, "남은 시간 4분 59초", "유효 시간 31:00" 버림, 안내 문장 두 예("카카오톡 메시지를 확인해 주세요", "네이버앱에서 인증해 주세요"), 패널 안 단추만 오르고 머리말, 꼬리말과 다른 호스트 링크는 빠짐, 시간 지남 문장, 글쓰기 칸과 단추 41개인 "로그인 뒤 같은 주소" 화면의 `writing`/`clickables`, `press` 가 같은 `n` 과 글에만 `ok` 이고 덮인 단추는 `ok: false`, 칸 값이 답에 없음.

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests '*ApprovalScreenTest' --tests '*LoginScreenScriptTest' --tests '*BrowserLoginsTest' --tests '*BrowserLoginDriverTest' --tests '*BrowserReloginTest' --tests '*HandoffLoginsTest' --tests '*BrowserLoginRequesterTest'
cd web && HEAVY_SLOTS=2 orch slot heavy -- pnpm test:browser:pure test/browser/login-screen-script.spec.ts
cd backend && ./gradlew checkstyleMain checkstyleTest spotlessCheck
node scripts/checks/check-file-length.mjs
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/resources/browser/login-screen.js` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/domain/ApprovalScreen.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/LoginScreenScript.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/BrowserLoginScreen.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/dto/LoginApproval.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/dto/LoginTab.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/dto/LoginCardState.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/LoginEntry.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/BrowserLogins.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/BrowserLoginDriver.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/browser/login/ApprovalScreenTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/browser/login/application/LoginScreenScriptTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/browser/login/application/BrowserLoginsTest.java` | 수정 |
| `web/test/browser/login-screen-script.spec.ts` | 신규 |
| `web/test/browser/playwright.pure.config.ts` | 수정 |
