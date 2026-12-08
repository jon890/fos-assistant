# Phase 04. 로그인한 적 있는 조합에서 서버가 계정 항목 고르기(카드 조회)

**Execution profile**: deep

## 목표

카드 조회가 계정 고르기 판단을 받으면, 그 사이트에 그 제공자로 로그인한 적이 있고 동의 안내가 없을 때만, 저장 아이디와 글자가 같은 항목 하나나 기억한 계정 HMAC 을 모두 품은 항목 하나를 서버가 누른다. 그 밖에는 phase 03 의 목록 카드다.

**범위 외**: 바로 로그인 길(phase 05).

## 컨텍스트

**요구사항**: REQ26, REQ30

**근거 문서**: `docs/features/browser/in-chat-login/design.md` 의 "PR8 값 넣기와 제출의 경계" 의 다섯 행 표(저장 아이디와 같은 계정 항목, 기억한 계정 항목), "PR9 동의와 계정 고르기", `docs/features/browser/in-chat-login/spec.md` 의 REQ30, DECISION80, DECISION81.

- 서버가 사람 없이 누르는 선례는 `LoginJudging.code()` 와 `requestAllowed()` 다. 누르기는 `LoginElements.press(userId, LoginTab, Doc, Element)` 이고 같은 문서와 맨 위 요소를 다시 본다.
- 저장 아이디는 `SavedLogins.target(userId, accountSite)`(스위치, `READY`, 값 여부)로 보고 `SavedLogins.open(userId, accountSite, Set.of("username"))` 로 푼다. 풀기 전에 `SavedLoginWorkLogs.opening(userId, executionId, site)` 로 작업 기록을 남기고, 남기지 못하면 풀지 않는다. 끝에 `finished(id, DONE|FAILED)`.
- 사이트 줄의 방식은 `SavedLogins.method(userId, site)`(스위치가 켜진 줄만)다.

## 의도 메모

- 서버가 고르는 조건(모두 참이어야 한다): 판단이 `account` 이고 `consent` 가 null(허용 단추만 있어도 누르지 않는다), 간편 로그인 진행이 있고 `sameSite` 가 아니며 `account` 탭이 있고 판단한 탭이 그 탭, 그 화면이 `https` 이고 등록 도메인이 `ProviderStage.accountSite` 이며 로그인을 막는 사이트(`BrowserSiteBlocks.loginForUser`)가 아니고, 사이트 줄의 방식이 `PROVIDER` 이고 `sameProvider(stage.site, stage.label)` 이며 방식의 `site` 가 있으면 `accountSite` 와 같고, 이 문서(탭과 `timeOrigin`)에서 아직 해 보지 않았다.
- 차례: 저장 아이디가 맞는 항목이 하나면 그것, 아니면 기억한 `account`(비면 건너뛴다)를 모두 품은 항목이 하나면 그것. 아니면 누르지 않는다.
- 문서마다 한 번만 해 본다(`ProviderStage.accountTried`). 2초마다 오는 카드 읽기가 아이디를 다시 풀지 않는다.
- 누르면 고른 항목의 덩어리 HMAC 을 `chosenAccount` 에 두고, 그 판단을 `judges.forget` 과 `entry.shown = null` 로 지운 뒤 `JUDGING` 카드를 돌려준다.
- 풀어 쓴 아이디 바이트는 비교 뒤 바로 지운다. 덩어리 글과 아이디는 로그에 넣지 않는다. 로그는 사이트와 고른 길(아이디, 기억)만이다.
- 예외는 잡아 누르지 않은 것으로 본다.

## 작업 항목

### 1. `AccountPicks`

- `boolean press(LoginEntry entry, String tab, JudgeSlot.Result result)`: 위 조건과 차례. `Optional<LoginScreenDigest.Element> choose(...)` 를 따로 두어 테스트한다.

### 2. `LoginJudging.account`

목록을 만들기 전에 `AccountPicks.press` 를 부르고 참이면 `JUDGING` 카드를 돌려준다.

### 3. 테스트 `backend/core/src/test/java/com/bifos/assistant/browser/login/application/AccountPicksTest.java`(신규)

HMAC 은 사용자 번호를 key 에 섞는 실제 HMAC-SHA256 대역 `OwnedTextCipher` 로 만든다. 사이트 줄과 제공자 줄은 `SavedLogins` mock 으로 준다.

- 처음 쓰는 조합(사이트 줄 방식 없음, 저장 아이디가 맞는 항목 하나)이면 누르지 않는다.
- 동의 안내가 있으면(`consent.items`) 누르지 않는다. 허용 단추만 있는 `consent` 도 누르지 않는다.
- 모델이 동의 화면을 놓친 판단(`stage=account`, `consent=null`, 항목에 이메일이 든 "○○로 계속" 허용 단추 하나)에서, 그 글이 저장 아이디와 다르면 누르지 않는다.
- 같은 글자의 계정 항목이 둘이면 누르지 않는다.
- 다른 사용자의 key 로 만든 HMAC 이 사이트 줄에 있으면 누르지 않는다.
- 기억한 계정이 화면에 없고 이름만 같은 다른 계정이 있으면 누르지 않는다.
- 기억한 `account` 가 비고 저장 아이디도 없으면 항목이 하나여도 누르지 않는다.
- 저장 아이디와 같은 항목 하나, 기억한 계정 항목 하나는 누르고 `chosenAccount` 를 둔다.
- 같은 문서는 두 번째 읽기에서 아이디를 다시 풀지 않는다.
- 계정 로그인 탭이 아니거나 등록 도메인이 제공자가 아니면 누르지 않는다.
- 작업 기록을 남기지 못하면 아이디를 풀지 않는다.

`LoginJudgingTest`: `account` 판단에서 서버가 누르면 `JUDGING` 카드.

## 검증

```bash
cd backend && ./gradlew :core:test --tests 'com.bifos.assistant.browser.login.*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/AccountPicks.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginJudging.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/AccountPicksTest.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginJudgingTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/JudgeDoubles.java` | 수정 (AccountPicks 대역 의존) |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/ProviderLoginsTest.java` | 수정 (생성자 인자) |
