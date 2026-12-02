# Phase 01. browser.login 의 다시 로그인과 시도 기록

**Execution profile**: standard

## 목표

저장한 로그인으로 멈춘 탭의 사이트에 다시 로그인하는 `BrowserRelogin.attempt` 를 만든다. 꺼내기 전 확인 5단계, 같은 사용자와 사이트의 한 자리, 결과 표대로 줄 상태와 기록을 바꾼다.

**범위 외**: 넘기기 닫기, 알림, 대기 메시지(phase 02). `browser.login` 은 층 순서상 `connector` 를 부르지 않고 결과만 돌려준다.

## 컨텍스트

**요구사항**: REQ5, REQ12, REQ14, REQ15

**근거 문서**: `docs/features/browser/in-chat-login/design.md` 의 "PR3 꺼내기 전 확인", "PR2 사용 기록", "PR1 로그인 탭과 잠금"

- 운전기 `backend/src/main/java/com/bifos/assistant/browser/login/application/BrowserLoginDriver.java` 의 `open`, `fill`, `close` 를 그대로 쓴다. `fill` 은 판정한 단계의 카드 칸과 넘긴 칸이 같을 때만 넣는다.
- 카드 진행 기록 `BrowserLogins.java` 는 넘기기 공개 번호마다 로그인 탭을 쥔다. 다시 로그인이 실패하면 그 탭을 카드 기록으로 넘긴다(`adopt`).
- 기록 JSON 은 `SavedLoginHistory` 다. `attempts` 는 최근 1시간의 실제 시도만 담는다.

## 의도 메모

- `BrowserRelogin` 과 `BrowserLogins` 가 서로를 부르면 순환이라 진행 표(같은 사용자의 다시 로그인 중 여부)는 작은 부품 `ReloginGate` 에 둔다. 카드 `POST` 와 원격 화면 열기는 그 표를 보고 `BROWSER_LOGIN_BUSY` 로 거절한다.
- 비밀번호만 받는 화면에는 같은 시도에서 아이디 단계를 넣었을 때만 넣는다(설계 DECISION4).
- "같은 실행에서 시도한 적" 은 메모리의 (사용자, 사이트, 실행) 표로 본다. Control Plane 이 다시 뜨면 잊어도 `attempts` 상한(3개)이 막는다.

## 작업 항목

### 1. `SavedLoginHistory`, `LoginForm` 의 작은 더하기

`SavedLoginHistory.attempt(Instant)` 는 시도 시각을 더하고 1시간 밖을 뺀다. `attempts()` 를 연다. `LoginForm.sureWrong(Progress)` 는 문서 새로 열림이나 `aria-invalid` 일 때 참이다.

### 2. `SavedLogins` 의 꺼내기와 기록

`target(userId, site)` 는 값이 있고 `enabled`, `READY` 인 줄의 `login_host` 와 최근 시도 수를 돌려준다. `open(userId, site)` 는 두 값을 바이트로 푼다. `markAttempt(userId, site)` 는 운전기를 돌리기 직전 시도 시각을 더한다. `record(userId, site, event, reason)` 는 기록을 더하고 `USED` 면 `last_used_at`, `wrong_password` 면 `RECHECK` 로 바꾼다. 줄이 없으면 아무것도 하지 않는다. 모두 버전 조건 갱신을 다시 해 보는 지금 `retrying` 을 쓴다.

### 3. `ReloginGate`, `BrowserRelogin`, `BrowserLogins.adopt`

`BrowserRelogin.attempt(userId, tab, originExecutionId)` 가 설계 표의 순서로 확인하고, 시도하면 운전기로 넣은 뒤 `Relogin` 결과(결과 종류, 사이트, 남긴 로그인 탭)를 돌려준다. `DONE` 이면 로그인 탭을 닫고, 아니면 탭을 결과에 남긴다. 부르는 쪽은 `BrowserLogins.adopt(key, userId, result)` 로 카드에 넘기거나 `discard(userId, result)` 로 닫는다. 카드에 넘기는 것은 탭과 진행뿐이고 푼 값은 넘기지 않는다. 넘기기가 이미 닫혔거나 기록이 있으면 `adopt` 가 탭을 닫는다. 같은 시도를 기다린 두 번째 요청은 탭 없는 결과를 받는다.

판정은 저장한 로그인 호스트를 기준으로 한다. 그 호스트의 보안문자나 인증번호처럼 사람이 풀 화면(`UNKNOWN`, `CODE`)은 막지 않고 시도하지 않는다.

### 4. `BrowserReloginTest`, `SavedLoginsTest`

가짜 운전기로 결과 표의 행마다 줄 상태와 기록, 시도 수, 같은 실행의 두 번째 시도 거절, 동시 두 요청에 운전기 한 번, 다시 로그인 중 카드 `POST` 의 `BROWSER_LOGIN_BUSY`, 설정 꺼짐을 본다.

## 검증

```bash
cd backend && ./gradlew test --tests '*BrowserReloginTest' --tests '*SavedLoginsTest' --tests '*BrowserLoginsTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/browser/login/domain/SavedLoginHistory.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/login/domain/LoginForm.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/SavedLogins.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/BrowserLogins.java` | 수정 (진행 기록 클래스를 `LoginEntry.java` 로 옮기는 이동 커밋을 먼저 둔다) |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/LoginEntry.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/domain/entity/BrowserSavedLogin.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/login/domain/type/ReloginOutcome.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/dto/SavedLoginTarget.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/browser/login/SavedLoginsTest.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/ReloginGate.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/BrowserRelogin.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/dto/Relogin.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/browser/login/application/BrowserReloginTest.java` | 신규 |
