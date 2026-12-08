# Phase 03. 카드의 동의와 계정 목록, 사람의 누르기와 기억

**Execution profile**: deep

## 목표

카드 조회가 판단 `consent`, `account` 를 카드 단계로 보이고, 사람이 누른 허용 단추와 계정 항목만 `action` 입구로 누르며, 사람이 고른 계정을 로그인이 끝날 때 사이트 줄에 HMAC 으로 기억한다. 웹이 두 단계를 받아 지금처럼 "화면에서 직접 할게요" 로 그리게 하는 작은 연결을 둔다.

**범위 외**: 서버가 사람 없이 계정 항목을 고르는 것(phase 04), 바로 로그인 길(phase 05), 웹의 동의와 계정 카드 화면(PR9b4).

## 컨텍스트

**요구사항**: REQ26, REQ30

**근거 문서**: `docs/features/browser/in-chat-login/design.md` 의 "PR9 동의와 계정 고르기", "PR8 단계와 카드", 설계 DECISION47, `docs/features/browser/in-chat-login/spec.md` 의 DECISION80, DECISION81.

- 카드 조회는 `LoginJudging.state`(`backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginJudging.java`)가 판단 단계마다 카드를 만든다. 지금 `CONSENT`, `ACCOUNT` 는 `default -> unknown` 이다. 카드에 단추를 올리는 선례는 같은 파일의 `code()` 다(`entry.elementId`, `entry.actions.put(id, new LoginEntry.Pick(...))`).
- 사람의 카드 단추는 `LoginApprovals.action` 이 `entry.actions` 의 `Pick` 으로 누른다. 누를 수 있는 단계는 `PRESSABLE_STEPS` 다.
- 간편 로그인 진행은 `ProviderStage` 이고, 끝나면 `BrowserLogins.finish` 와 `ProviderRelogin.pressed` 가 `SavedLogins.rememberProvider(..., entry.provider.method())` 로 방식을 기록한다.
- 데이터 key 의 쓰임별 HMAC 은 `OwnedTextCipher.mac(KeyOwner.user(userId), purpose, text)`(`crypto/domain/OwnedTextCipher.java`, 구현 `DataKeyService`)다. 암호화가 꺼져 있으면 빈 값, key 를 풀지 못하면 `IllegalStateException` 이다.
- 웹 응답 검사 `safeLoginCardState`(`web/src/lib/handoff-login.ts`)는 모르는 단계면 null 이고 카드 라우트가 502 를 돌려준다(코디네이터가 단계 목록에 두 값을 더하는 작은 연결만 허락했다, 2026-12-09).

## 의도 메모

- `SavedLogins.java` 는 파일 길이 상한(500줄)에 닿아 있다. 새 메서드를 더하지 않고, `rememberProvider` 의 `row.rememberMethod(method.toJson(), host)` 한 줄을 `method.keepingAccountOf(before).toJson()` 으로, 목록의 `LoginMethod.parse(...)` 한 줄에 `.map(LoginMethod::withoutAccount)` 를 붙인다.
- HMAC 계산은 이 phase 에서 `AccountPicks`(새 빈) 의 `macs` 로 둔다. phase 04 가 같은 빈에 고르기를 더한다. `AccountPicks` 의 의존은 `SavedLogins`, `SavedLoginWorkLogs`, `LoginElements`, `OwnedTextCipher`, `BrowserSiteBlocks` 뿐이다. `LoginJudging`, `SavedLoginFill`, `ProviderSteps`, `LoginApprovals`, `BrowserLogins` 는 주입하지 않는다(빈 순환을 막는다).
- 동의 카드와 계정 목록은 판단한 탭이 값을 넣을 탭(`entry.working().tab()`)일 때만 단추 번호를 낸다. 아니면 누를 곳이 없어 `UNKNOWN` 이다. 허용 단추가 없거나 누를 수 없으면(`LoginEntry.pressable`) `UNKNOWN` 이다. 계정 목록이 비면 `UNKNOWN` 이다.
- 이 PR 의 동의와 계정 카드는 `screen` 을 `primary` 로 보낸다. PR9b4 가 카드를 그리기 전까지 웹이 지금처럼 큰 "화면에서 직접 할게요" 를 보이게 하려는 것이다.
- 사람이 고른 계정의 기억은 간편 로그인 진행(`entry.provider`)이 있을 때만 `ProviderStage.chosenAccount` 에 두고, 로그인이 끝날 때 `method()` 가 넣는다. 끝까지 가지 못한 고르기는 기억하지 않는다. HMAC 을 만들지 못하면 기억하지 않는다.
- 동의 항목 글은 10개까지, 각 글은 글 덩어리 그대로(200자 이하)다.

## 작업 항목

### 1. 새 `browser/login/application/AccountPicks.java`(빈)

- `Optional<List<String>> macs(Long userId, List<String> chunks)`: 쓰임 이름 `login_account` 의 HMAC 32바이트를 앞 16바이트 base64url(패딩 없음)로. 빈 값이나 `IllegalStateException` 이면 빈 값이다.

### 2. `LoginEntry.Pick`, `ProviderStage`

- `Pick` 에 `List<String> account`(계정 항목의 덩어리, 아니면 빈 목록)를 더하고 지금 3인자 생성자를 남긴다. `toString` 이 덩어리를 내지 않게 한다.
- `ProviderStage` 에 `List<String> chosenAccount`(빈 목록 시작)를 더하고 `method()` 가 `withAccount(chosenAccount)` 를 넣는다.

### 3. `LoginJudging`

- `state` 의 switch 에 `CONSENT -> consent(...)`, `ACCOUNT -> account(...)`.
- `consent`: 항목 글과 허용 단추 `Pick`(종류 `consent-allow`)으로 `LoginCardState.Consent(items, allowId)`.
- `account`: 항목마다 `Pick`(종류 `account`, `AccountItems` 의 덩어리를 둔다)과 `LoginCardState.Account(id, texts)`, `consent.items` 가 있으면 `Consent(items, null)`. 허용 단추 번호는 항목에서 뺀다.

### 4. `LoginApprovals`

- `PRESSABLE_STEPS` 에 `CONSENT`, `ACCOUNT`.
- 누른 `Pick` 의 `account` 가 비지 않았고 `entry.provider` 가 있으면 누른 뒤 `AccountPicks.macs` 로 `chosenAccount` 를 둔다.

### 5. `SavedLogins`

위 의도 메모의 두 줄만 바꾼다.

### 6. 웹 단계 목록

`web/src/lib/handoff-login.ts` 의 `LoginStep` 타입과 `STEPS` 에 `CONSENT`, `ACCOUNT` 를 더한다. 그 밖의 웹 동작은 바꾸지 않는다.

### 7. 테스트

- `LoginJudgingTest`: `consent` 판단이 `CONSENT` 카드(항목 글, 허용 단추 id, `screen` 이 `primary`)이고 허용 단추를 누르지 않음(`LoginElements.press` 가 불리지 않음). "허용을 눌러 계속하세요" 글이 있어도 같다. `account` 판단이 목록 카드이고 동의 안내가 있으면 `consent.items` 를 함께 보냄. 멈춘 탭의 판단이면 `UNKNOWN`.
- `LoginApprovalsTest`: `CONSENT` 의 허용 단추 id 를 `action` 으로 누름, 계정 항목을 누르면 `chosenAccount` 가 생김, 카드에 없는 id 는 누르지 않음.
- `LoginMethodTest`: `keepingAccountOf` 가 같은 제공자의 지난 `account` 를 남기고 다른 제공자면 버림.
- `web/test/unit/handoff-login.test.ts`(있는 테스트 파일에 더한다): `CONSENT`, `ACCOUNT` 단계와 `screen: primary` 응답을 받아들이고 `screen` 이 `primary` 다.
- `LoginJudgeNoSiteRulesTest` 의 `FILES` 에 `application/AccountPicks.java`.

## 검증

```bash
cd backend && ./gradlew :core:test --tests 'com.bifos.assistant.browser.login.*'
node scripts/checks/check-file-length.mjs
cd web && node --test test/unit/handoff-login.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/AccountPicks.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginJudging.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginEntry.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/ProviderStage.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginApprovals.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/SavedLogins.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginJudgingTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginApprovalsTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/JudgeDoubles.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/ProviderLoginsTest.java` | 수정 (생성자 인자) |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginJudgeNoSiteRulesTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/LoginMethodTest.java` | 수정 |
| `web/src/lib/handoff-login.ts` | 수정 |
| `web/test/unit/handoff-login.test.ts` | 수정 |
