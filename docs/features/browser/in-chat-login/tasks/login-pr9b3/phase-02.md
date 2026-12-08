# Phase 02. 계약과 도메인 모양

**Execution profile**: deep

## 목표

카드 단계 `CONSENT`, `ACCOUNT` 와 응답 칸을 계약에 먼저 더하고, 계정 항목의 글 덩어리 맞추기와 방식 기록의 `account` 칸을 도메인에 둔다.

**범위 외**: 카드 조회와 누르기 흐름(phase 03), 바로 로그인 길(phase 04), 웹(PR9b4).

## 컨텍스트

**요구사항**: REQ26, REQ30

**근거 문서**: `docs/features/browser/in-chat-login/spec.md` 의 REQ26, REQ30, DECISION80, DECISION81, `docs/features/browser/in-chat-login/design.md` 의 "PR9 동의와 계정 고르기", 설계 DECISION47, "PR8 화면 요약" 의 `within`.

- 카드 응답은 `LoginCardState`(`backend/core/src/main/java/com/bifos/assistant/browser/login/application/dto/LoginCardState.java`)를 컨트롤러가 그대로 돌려준다. 계약은 `contracts/control-plane/chat.yaml` 의 `LoginCardState` 다.
- 방식 기록은 `LoginMethod`(`browser/login/domain/LoginMethod.java`) JSON 이 `browser_saved_login.login_method`(VARCHAR 1000)에 들어간다. 목록 API(`SavedLoginList.Item.method`)가 같은 레코드를 그대로 내보낸다.
- 화면 요약의 글 덩어리 `Text.within` 은 그 글을 품은 가장 가까운 누를 수 있는 요소 번호다(`LoginScreenDigest`).

## 의도 메모

- 기억은 항목 안 글 덩어리마다의 HMAC 목록(앞 3개)으로 두고, 기억한 값을 모두 품은 항목 하나만 고른다. 덩어리 하나만 맞으면 고르는 방식은 이름이 같은 다른 계정을 고를 수 있어 버렸다.
- HMAC 은 32바이트를 앞 16바이트로 잘라 base64url(22자)로 둔다. 칸 상한 1000자 안에 들어가게 하려는 것이고, 한 화면 8개 항목 사이의 충돌은 무시할 수 있다.
- 저장 아이디와 덩어리는 "글자가 같다" 를 앞뒤 공백을 지우고 이어진 공백을 하나로 둔 뒤 바이트가 같은 것으로 본다. 대소문자를 접지 않는다(스펙 DECISION81 의 "글자가 똑같은").

## 작업 항목

### 1. `contracts/control-plane/chat.yaml` 와 변경 조각

- `LoginCardState.step` enum 에 `CONSENT`, `ACCOUNT` 를 더한다.
- `consent`(nullable 객체 `LoginConsent`: `items` 글 배열, `allow` 허용 단추 id, nullable)와 `accounts`(배열 `LoginAccount`: `id`, `texts` 글 배열)를 더한다. 독립 스키마로 두고 `$ref` 로 연결한다.
- `contracts/changes/login-pr9b3.minor.md` 한 줄.
- 계약의 `LoginCardState` 는 이미 코드보다 늦다(`QUESTION`, `CAPTCHA`, `codeRequests`, `providers` 가 없음). 그 차이는 이 PR 범위 밖이고 PR 본문에 적는다.

### 2. `LoginStep`, `LoginCardState`

- `LoginStep` 에 `CONSENT`, `ACCOUNT` 를 더한다.
- `LoginCardState` 에 `Consent consent`, `List<Account> accounts` 를 더하고 `withConsent(Consent, List<Account>)` 를 둔다. 기존 생성자는 둘을 null, 빈 목록으로 채운다.

### 3. `LoginMethod.account`

- 칸 `List<String> account`(JSON 이름 `account`, 비면 JSON 에서 뺀다)를 더한다. `provider(...)` 는 빈 목록이다. `withAccount(List<String>)`, `withoutAccount()` 를 둔다.
- `choose(label)` 는 고른 단추가 지금과 같은 제공자면 `account` 를 남기고 아니면 비운다.
- `toJson()` 이 1000자를 넘으면 `account` 를 뺀 JSON 을 돌려준다.
- `keepingAccountOf(Optional<LoginMethod> before)`: 새 방식에 `account` 가 없고 지난 방식이 같은 제공자면 지난 `account` 를 남긴 방식. `SavedLogins.rememberProvider` 가 phase 03 에서 한 줄로 부른다.

### 4. 새 `browser/login/domain/AccountItems.java`

- `AccountItems.of(LoginScreenDigest, List<Integer> accounts)` 가 항목마다 글 덩어리(같은 화면의 `within == n` 글, 없으면 요소 `label`)를 정리해 둔다.
- `byUsername(byte[] username)`: 정리한 덩어리 하나가 아이디 바이트와 같은 항목이 하나뿐이면 그 요소. 받은 바이트는 지운다.
- `byRemembered(List<String> remembered, Function<String, Optional<String>> mac)`: 덩어리(앞 3개)의 HMAC 집합이 기억한 값을 모두 품는 항목이 하나뿐이면 그 요소. **기억한 값이 비었으면 늘 빈 값이다.** 비어 있으면 모든 항목이 조건을 맞춰, 항목이 하나인 화면에서 아무 계정이나 눌리기 때문이다(지금 운영의 방식 기록은 모두 `account` 가 없다).
- 빈 덩어리(정리한 뒤 빈 글)는 뺀다. 덩어리 글은 로그와 `toString` 에 넣지 않는다.
- 후보 항목에서 `exclude`(동의 허용 단추 번호)는 뺀다.
- `chunks(n)`: 그 항목의 덩어리(앞 3개).

### 5. 테스트

- `backend/core/src/test/java/com/bifos/assistant/browser/login/AccountItemsTest.java`(신규): 같은 글의 항목이 둘이면 고르지 않음, 기억한 계정이 화면에 없으면(이름만 같은 다른 계정) 고르지 않음, 기억한 값이 비면 항목이 하나여도 고르지 않음, 하나면 고름, 공백 정리, 대소문자가 다르면 고르지 않음.
- `LoginJudgeNoSiteRulesTest` 의 `FILES` 에 `domain/AccountItems.java` 를 더해 사이트 이름이 없는지 본다(스펙 REQ28).
- `backend/core/src/test/java/com/bifos/assistant/browser/login/LoginMethodTest.java`: `account` 왕복, 같은 제공자 `choose` 는 남기고 다른 제공자는 비움, 긴 JSON 은 `account` 를 뺌.

## 검증

```bash
cd backend && ./gradlew :core:test --tests 'com.bifos.assistant.browser.login.AccountItemsTest' --tests 'com.bifos.assistant.browser.login.LoginMethodTest'
pnpm --dir web contracts:lint
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `contracts/control-plane/chat.yaml` | 수정 |
| `contracts/changes/login-pr9b3.minor.md` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/domain/type/LoginStep.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/dto/LoginCardState.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/domain/LoginMethod.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/domain/AccountItems.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/AccountItemsTest.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/LoginMethodTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginJudgeNoSiteRulesTest.java` | 수정 |
