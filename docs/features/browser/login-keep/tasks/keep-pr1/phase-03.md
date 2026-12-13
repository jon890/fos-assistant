# Phase 03. 승인 화면의 기기 기억과 로그인 뒤 유지 질문

**Execution profile**: standard

## 목표

판단 단계를 카드 단계나 흐름의 다음 동작으로 바꾸는 모든 자리가 `approval` 의 `keep` 을 켜고 `KEEP_ASK` 를 처리해, 유지 질문 화면 때문에 로그인이 사람에게 넘어가지 않게 한다.

**범위 외**: 원격 화면의 "다 했어요"(phase 04).

## 컨텍스트

**요구사항**: REQ2, REQ7

**근거 문서**: `docs/features/browser/login-keep/design.md` 의 "길마다 켜는 자리" 표와 그 아래 자리 표, "누른 뒤", 설계 DECISION13

지금 아래 자리들은 모르는 단계를 `default` 로 `UNKNOWN` 에 보낸다. `KEEP_ASK` 를 하나라도 빠뜨리면 그 길의 로그인이 사람에게 넘어간다.

| 자리 | 파일 |
| --- | --- |
| 카드 판단(`state`, 뒤 따라가기도 쓴다) | `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginJudging.java` |
| 다시 로그인과 바로 로그인의 판단 순환(`fillLogged`, `stepOf`) | `backend/core/src/main/java/com/bifos/assistant/browser/login/application/SavedLoginFill.java` |
| 끝 확인(`ended`) | `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginEndCheck.java` |
| 간편 로그인 계정 탭 | `AccountPicks.afterAccountTab` 이 모르는 단계를 `OTHER` 로 돌리는 분기(101~110행 근처), `ProviderSteps.pickAccount`(297~303행 근처) |
| 다시 로그인의 끝 분기 | `BrowserRelogin.java` 의 `DONE` 비교(407행 근처)와 `ProviderRelogin.java` 의 `DONE` 비교(114행 근처) |

## 의도 메모

- `keep_ask` 를 누른 뒤에는 화면이 바뀌기를 지금 제출 뒤처럼 기다리고(`BrowserLoginDriver.settle` 이나 `await`) 다시 판단한다. 다시 판단은 진행 기록마다 20번 상한(`JudgeSlot`)에 센다.
- `LoginJudging.state` 는 카드 GET 이 잠금을 쥔 채 부르고, 판단이 진행 중이면 같은 `entry.shown` 으로 되풀이해 불린다. 그래서 동기 판단(`judging.now`)을 부르지 않는다. 누른 뒤 누르기 차례(`entry.presses`)를 올리고, 뒤에서 판단하게 하는 지금 길(`card(entry, tab, formState, true)`, `JUDGING` 을 돌려줌)로 넘긴다.
- `done` 처리로 가는 것은 동의 낱말이나 경계에 걸려 누르지 않았을 때뿐이다. 같은 문서에서 이미 해 본 `keep_ask` 는 `done` 이 아니다. 누른 뒤 아직 화면이 바뀌지 않은 것이므로 뒤 판단을 기다린다.
- 켠 사이트에는 서버가 직접 눌러 켠 것만 더한다. 이미 켜져 있던 선택은 더하지 않는다(스펙 REQ3, DECISION11 의 "실제로 켰을 때만", 설계 "답 끝 안내 줄" 의 예약 작업 문단).
- 흐름 조건: `approval` 의 `keep` 은 그 흐름에서 우리가 값을 제출한 뒤에만, `keep_ask` 는 우리가 제출한 뒤에만 누른다(원격 화면의 "다 했어요" 는 phase 04).

## 작업 항목

### 1. `LoginJudging.state`

- `APPROVAL`: 승인 카드를 돌려주기 전에 `driver.keep(...)` 으로 기기 기억을 켠다. 누른 직후 읽은 켜짐이 참이면 `keptSites` 에 더한다. `LoginJudging` 에 `BrowserLoginDriver` 를 주입한다.
- `KEEP_ASK`: 유지 단추를 누르고(대화 상자 글 확인 포함) 누르기 차례를 올린 뒤 뒤 판단 길로 넘겨 `JUDGING` 을 돌려준다. 누른 단추가 유지 질문이었으면 `keptSites` 에 더한다. 동의 낱말이나 경계로 누르지 않았으면 `done(entry, tab, result, formState)` 로 간다. 같은 문서에서 이미 해 봤으면 `JUDGING` 을 돌려준다.

### 2. `SavedLoginFill`

- `fillLogged` 의 판단 순환에서 `KEEP_ASK` 를 만나면 누르고 다시 판단한다. `APPROVAL` 이면 승인 카드로 넘기기 전에 켠다.
- `stepOf` 의 `KEEP_ASK` 는 누르지 못한 경우의 끝으로 본다(`DONE` 판단과 같게 끝 확인).

### 3. `LoginEndCheck` 와 `LoginJudge`

끝 확인 화면이 `keep_ask` 면 로그인은 끝난 것으로 본다(`LoginEndCheck` 의 138행 근처 조건). 누르는 것은 로그인 탭 판단에서만 한다.

### 4. `ProviderSteps`, `AccountPicks`

- `AccountPicks.afterAccountTab`: 계정 탭 판단이 `KEEP_ASK` 면 `OTHER` 로 돌리지 않고 유지 단추를 누른 뒤 사이트로 돌아오기를 기다린다. `APPROVAL` 이면 승인 카드로 넘기기 전에 켠다.
- `ProviderSteps.pickAccount`: 계정 탭 단계 비교에 `KEEP_ASK` 를 더한다.
- 켠 사이트는 제공자의 등록 도메인(`entry.workingSite()`)이다(설계 DECISION9).

### 4-1. `BrowserRelogin`, `ProviderRelogin`

`DONE` 비교 자리에서 `KEEP_ASK` 를 그대로 끝으로 보지 않는다. 판단 순환(`SavedLoginFill`)이 이미 누르고 다시 판단한 결과를 받으므로, 순환이 `KEEP_ASK` 를 돌려줄 때는 누르지 못한 경우이고 `DONE` 과 같게 끝 확인으로 간다.

### 5. 테스트

- `LoginJudgingTest`: 승인 판단에서 기기 기억을 켠 뒤 승인 카드, `KEEP_ASK` 판단에서 유지 단추를 누르고 다시 판단, 동의 글이 있는 유지 질문은 누르지 않고 끝 처리.
- `SavedLoginFillTest`: 저장한 로그인으로 제출한 뒤 유지 질문이 나오면 누르고 `DONE`, 인증번호 단계의 기기 기억은 카드로 넘기기 전에 켬.
- `LoginEndCheckTest`: 끝 확인 화면이 `keep_ask` 면 끝.
- `AccountPicksTest` 나 `ProviderLoginsTest`: 제공자 화면의 유지 질문을 누르고 사이트로 돌아옴, 켠 사이트가 제공자 등록 도메인.
- `LoginCardFollowTest`: 뒤 따라가기가 `KEEP_ASK` 를 만나도 `UNKNOWN` 으로 펼치지 않음.
- `LoginJudgingTest`: 같은 문서에서 이미 해 본 `KEEP_ASK` 는 끝 처리로 가지 않고 `JUDGING`, 이미 켜져 있던 기기 기억은 켠 사이트에 없음.
- `LoginJudging` 생성자에 driver 를 더하면 직접 조립하는 테스트(`LoginJudgingRejectedTest`, `BrowserLoginsUnjudgedTest`, `BrowserLoginsRejectedTest`, `LoginCardRepeatTest`, `LoginApprovalsTest` 등)의 조립을 맞춘다.

판단 답은 `JudgeDoubles` 의 가짜 Hermes 답 모양으로 준다(rule-64).

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests 'com.bifos.assistant.browser.login.*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginJudging.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/SavedLoginFill.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginEndCheck.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/ProviderSteps.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/AccountPicks.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/BrowserRelogin.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/ProviderRelogin.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginJudgingTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/SavedLoginFillTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginEndCheckTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/AccountPicksTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/ProviderLoginsTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginCardFollowTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/JudgeDoubles.java` | 수정 |
