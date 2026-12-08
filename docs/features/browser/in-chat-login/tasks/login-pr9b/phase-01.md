# Phase 01. 저장값을 줄의 등록 도메인 아래 로그인 화면에 넣는다

**Execution profile**: deep

## 목표

저장값과 카드 값을 넣는 호스트 조건을 "저장할 때의 로그인 호스트 하나"(`login_host`)에서 "그 줄의 등록 도메인 아래 `https` 최상위 화면"으로 넓힌다. 제공자 줄의 값이 제공자 사이트 자체의 다른 호스트 로그인 화면에도 들어가게 하려는 것이다(스펙 DECISION68, DECISION73, 설계 DECISION45).

**범위 외**: 같은 등록 도메인의 끼워진 화면(PR9b2). 바로 로그인의 차례(phase 02).

## 컨텍스트

**요구사항**: REQ8, REQ24

**근거 문서**: `docs/features/browser/in-chat-login/spec.md`, `docs/features/browser/in-chat-login/design.md` 의 "PR9 값을 넣는 범위", "PR9 제공자 도메인 흐름", `docs/adr/ADR-20261201-saved-login.md` 의 2026-12-04 개정

지금 `login_host` 와 같은지 보는 자리는 아래다(모두 `backend/core/src/main/java/com/bifos/assistant/browser/login/application/`).

| 파일 | 자리 |
| --- | --- |
| `BrowserRelogin.java` | `seated` 의 `!form.host().equals(target.loginHost())`, `drive` 의 `!entry.tab.loginHost().equals(loginHost)` |
| `ProviderRelogin.java` | `attempt` 의 `!entry.tab.loginHost().equals(target.loginHost())` |
| `SavedLoginFill.java` | `card` 와 `provider` 의 `!form.host().equals(target.get().loginHost())`, `provider` 의 `!form.host().equals(account.loginHost())` |
| `LoginFill.java` | `allowed` 의 `!digest.host().equals(tab.loginHost())` |
| `BrowserLoginDriver.java` | `fillHeld` 의 `!form.host().equals(tab.loginHost())`(판단 없이 판정 식으로 넣는 옛 길) |

등록 도메인은 `LoginSites.site(host)`, 같은 등록 도메인 아래인지는 `LoginSites.belongs(host, site)` 가 본다.
`SavedLoginTarget.loginHost` 는 넣기 조건에서 빠지고 마지막으로 쓴 호스트의 기록(`browser_saved_login.login_host`)으로만 남는다. `BrowserRelogin.seated` 가 로그인 탭을 열기 전에 만드는 진행(`driver.progress(userId, target.loginHost(), ...)`)은 멈춘 탭의 호스트(`form.host()`)로 바꾼다. 그때는 `entry.tab` 이 아직 없다.

**제출 뒤 끝 판정의 기준 호스트.** 판정 식(`LoginForm.step`)은 진행의 로그인 호스트를 떠났고 인증번호 칸이 없으면 `DONE` 이다(`LoginForm.java` 의 `codes == 0 && !sameHost`). 끝 확인의 `LoginEndCheck.left` 도 로그인 탭의 처음 호스트(`entry.tab.loginHost()`)를 떠났으면 끝으로 본다. 넣는 범위를 넓히면 처음 호스트가 아닌 같은 등록 도메인 호스트에서 넣고 제출할 수 있으므로, 그 호스트에 남은 승인 기다림이나 오류 화면을 끝으로 잘못 읽는다. 그래서 제출 뒤 진행의 로그인 호스트를 **값을 넣은 문서의 호스트**로 둔다.

남는 경계(코드가 모델 판단과 상관없이 본다): 진행 기록이 다루는 탭(`entry.working()`)에서만, `https` 최상위, 막는 사이트가 아님(`BrowserSiteBlocks.loginForUser`), 판단이 아이디나 비밀번호 칸을 고른 `credentials`(또는 처음 넣는 `wrong`) 화면, 비밀번호 칸 하나, 새 비밀번호 표시 없음, 비밀번호만의 화면은 설계 DECISION4.

## 의도 메모

- 카드로 사람이 넣는 값도 같은 `LoginFill.allowed` 를 지나므로 같은 범위를 쓴다. 사람이 넣는 값을 저장값보다 좁게 두면 같은 화면에서 카드는 넣지 못하고 저장값만 들어가는 어긋남이 생긴다.
- 기준 사이트는 그 넣기의 줄이다. 사이트 로그인 탭이면 `entry.site`, 간편 로그인의 계정 로그인 탭이면 `entry.workingSite()`(제공자 등록 도메인)다.

## 작업 항목

### 1. 넣기 경계의 호스트 조건

- `LoginFill.allowed`: `digest.host().equals(tab.loginHost())` 를 `LoginSites.belongs(digest.host(), entry.workingSite())` 로 바꾼다.
- `SavedLoginFill.card`: `form.host().equals(target.get().loginHost())` 를 `LoginSites.belongs(form.host(), site)` 로 바꾼다.
- `SavedLoginFill.provider`: 두 호스트 비교를 `LoginSites.belongs(form.host(), accountSite)` 하나로 바꾼다.
- `BrowserLoginDriver.fillHeld`: 로그인 탭의 처음 호스트의 등록 도메인 아래인지로 바꾼다.
- 클래스 Javadoc 과 주석의 "로그인 호스트에만 넣는다" 를 "줄의 등록 도메인 아래" 로 고친다. `SavedLoginTarget` 의 `loginHost` 설명도 고친다.

### 2. 제출 뒤 판정의 기준 호스트

- `LoginFill.fill` 이 제출 뒤 만드는 진행(`after`)의 로그인 호스트를 `tab.loginHost()` 대신 넣은 문서의 호스트(`digest.host()`)로 한다. `BrowserLoginDriver.fillHeld` 도 같다(넣은 판정 식 화면의 `form.host()`).
- `LoginEndCheck.left` 는 `entry.tab.loginHost()` 대신 진행의 로그인 호스트(`entry.progress.loginHost()`, 없으면 지금처럼 `entry.tab.loginHost()`)와 비교한다.

### 3. 다시 로그인의 호스트 조건

- `BrowserRelogin.seated` 와 `drive`, `ProviderRelogin.attempt` 의 호스트 비교를 `LoginSites.belongs(<호스트>, site)` 로 바꾼다. 다른 등록 도메인으로 옮겨 간 새 로그인 탭은 지금처럼 `NOT_LOGIN_PAGE` 로 막는다.

### 4. 이 phase 를 검증하는 테스트

- `LoginFillTest`: 같은 등록 도메인의 다른 호스트(`www.` 대신 `accounts.`) 로그인 화면에 넣는다. 다른 등록 도메인, `http`, 막는 사이트 호스트에는 넣지 않는다. 처음 로그인 호스트가 아닌 같은 등록 도메인 호스트에서 넣고 제출한 뒤 그 호스트에 승인 기다림 화면이 남으면 끝(`DONE`)이 아니고, 넘긴 진행의 로그인 호스트가 넣은 호스트다.
- `LoginEndCheckTest`: 진행의 로그인 호스트에 머물면 떠난 것으로 보지 않는다.
- `SavedLoginFillTest`: 저장할 때와 다른 호스트지만 같은 등록 도메인인 화면에 저장값을 넣는다. 계정 로그인 탭의 호스트가 제공자 줄의 `login_host` 와 달라도 같은 등록 도메인이면 넣는다.
- `BrowserReloginTest`, `BrowserLoginDriverTest`: 저장한 로그인 호스트와 다른 같은 등록 도메인 호스트의 멈춘 탭에서 다시 로그인한다. 다른 등록 도메인으로 옮겨 간 로그인 탭은 막는다. 지금 "`login_host` 밖" 을 막는다고 보는 테스트는 새 범위로 고친다.

## 검증

```bash
cd backend && ./gradlew :core:test --tests 'com.bifos.assistant.browser.login.application.LoginFillTest' --tests 'com.bifos.assistant.browser.login.application.SavedLoginFillTest' --tests 'com.bifos.assistant.browser.login.application.BrowserReloginTest' --tests 'com.bifos.assistant.browser.login.application.BrowserLoginDriverTest' --tests 'com.bifos.assistant.browser.login.application.LoginEndCheckTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginFill.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/SavedLoginFill.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/BrowserLoginDriver.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/BrowserRelogin.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/ProviderRelogin.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/dto/SavedLoginTarget.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginEndCheck.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginFillTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginEndCheckTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/SavedLoginFillTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/BrowserReloginTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/BrowserLoginDriverTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/ProviderLoginsTest.java` | 수정 (계정 사이트 아래 다른 호스트에도 넣음) |
