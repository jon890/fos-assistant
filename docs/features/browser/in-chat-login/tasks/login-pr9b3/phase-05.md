# Phase 05. 바로 로그인의 계정 고르기와 문서

**Execution profile**: deep

## 목표

바로 로그인(다시 로그인)과 카드의 간편 로그인이 계정 로그인 탭에서 계정 고르기나 동의 화면을 만나면, 판단해 phase 04 의 조건이 맞을 때만 서버가 계정 항목을 고르고, 고른 뒤 비밀번호 화면이면 저장값으로 넣고, 끝을 기다린다. 아니면 그 단계로 멈춰 카드로 간다. 설계와 스키마 문서, 기능 README 를 맞추고 계획 폴더를 지운다.

**범위 외**: 웹 카드 화면(PR9b4).

## 컨텍스트

**요구사항**: REQ26, REQ30

**근거 문서**: `docs/features/browser/in-chat-login/design.md` 의 "PR9 저장한 방식으로 바로 로그인" 의 결과 표(`consent`, 맞는 계정 항목이 없거나 처음 쓰는 조합의 `account` 는 멈추고 카드), "PR9 동의와 계정 고르기".

- `ProviderSteps.account`(`backend/core/src/main/java/com/bifos/assistant/browser/login/application/ProviderSteps.java`)는 계정 로그인 탭을 판정 식(`driver.judge`)으로 보고 아이디, 비밀번호 화면이면 `SavedLoginFill.provider` 로 넣는다. 그 밖의 화면은 그대로 돌려줘 `ProviderRelogin.pressed` 가 멈추고(`STOP`) 카드에 넘긴다.
- `SavedLoginFill.judgeNow(entry, tab)` 가 그 탭을 판단하고 `entry.shown` 에 둔다(판단할 실행 `judgeOrigin` 이 없으면 빈 값). `SavedLoginFill.stepOf` 는 지금 `CONSENT`, `ACCOUNT` 를 `UNKNOWN` 으로 둔다.
- `ProviderLoginsTest.java` 가 `ProviderSteps` 를 직접 만든다.

## 의도 메모

- 판정 식이 아이디, 비밀번호 화면이 아니고 `DONE` 도 아닌 계정 로그인 탭이거나, 저장값을 넣지 않았으면(`fill.provider` 가 빈 값) 그 탭을 판단한다. 판단 결과로 `AccountPicks.afterAccountTab(entry, tab, result)` 가 `PRESSED`, `ACCOUNT`, `CONSENT`, `OTHER` 를 돌려준다.
  - `PRESSED`: `driver.settle` 로 다시 보고 아이디, 비밀번호 화면이면 지금 넣기 길(`fill.provider`)을 한 번 더 탄다. 아니면 `afterFill` 로 사이트로 돌아왔는지 기다린다.
  - `ACCOUNT`, `CONSENT`: 그 단계의 판정을 돌려줘 멈춘다(다른 방식으로 넘어가지 않는다).
  - `OTHER`: 지금 판정 그대로다.
- `judgeOrigin` 이 없어 판단하지 못하면 지금 판정 그대로다.

## 작업 항목

### 1. `AccountPicks.afterAccountTab`

판단 결과로 위 넷 가운데 하나를 고른다. `ACCOUNT` 판단이면 `press` 를 부른다.

### 2. `ProviderSteps.account`

위 의도대로 고친다. `AccountPicks` 를 받는다.

### 3. `SavedLoginFill.stepOf`

`CONSENT -> LoginStep.CONSENT`, `ACCOUNT -> LoginStep.ACCOUNT`.

### 4. 문서

- `docs/features/browser/in-chat-login/design.md` "PR9 동의와 계정 고르기": `account` 가 항목 안 글 덩어리(앞 3개)마다의 HMAC 목록(16바이트 base64url)이고 모두 품은 항목 하나만 고른다는 것, 비면 기억한 길을 쓰지 않는다는 것, HMAC key 는 데이터 key 의 쓰임별 key(`OwnedTextCipher.mac`, 쓰임 `login_account`)라는 것, 기억은 로그인이 끝날 때만이라는 것, 카드 응답 칸 `consent`, `accounts` 와 이 PR 의 `screen: primary`.
- `backend/docs/data-schema.md` 의 `login_method` 설명에 `account`.
- `docs/features/browser/in-chat-login/README.md` 의 남은 PR 목록에서 PR9b3 를 머지된 것으로 옮긴다.
- 이 계획 폴더를 지운다.

### 5. 테스트

- `AccountPicksTest`: `afterAccountTab` 이 판단 `consent` 면 `CONSENT`, 맞는 항목 없는 `account` 면 `ACCOUNT`, 맞는 항목이 있으면 `PRESSED`, 판단이 없으면 `OTHER`.
- `SavedLoginFillTest`: 판단 `consent`, `account` 가 `CONSENT`, `ACCOUNT` 단계로 끝나는 사례.
- `ProviderLoginsTest`: 생성자 인자만 맞춘다.

## 검증

```bash
cd backend && ./gradlew :core:test --tests 'com.bifos.assistant.browser.login.*'
cd backend && ./gradlew checkstyleMain checkstyleTest spotlessCheck
node scripts/checks/check-file-length.mjs
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/AccountPicks.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/dto/AccountTab.java` | 신규 (서비스 안 중첩 타입은 private 이라 dto 로 둔다) |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/dto/LoginCardState.java` | 수정 (포맷) |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/domain/AccountItems.java` | 수정 (checkstyle) |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/LoginMethodTest.java` | 수정 (checkstyle) |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/ProviderSteps.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/SavedLoginFill.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/AccountPicksTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/SavedLoginFillTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/ProviderLoginsTest.java` | 수정 |
| `docs/features/browser/in-chat-login/design.md` | 수정 |
| `docs/features/browser/in-chat-login/README.md` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
