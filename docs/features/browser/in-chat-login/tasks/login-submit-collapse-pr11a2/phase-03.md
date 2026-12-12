# Phase 03. 글 없이 돌아옴, 확인 안 됨 저장, 다시 해 보기, 자동 로그인의 두 결과

**Execution profile**: standard

## 목표

넣은 칸이 글 없이 다시 보이면 `RETURNED`, 카드 값이 `REJECTED` 를 만나면 확인 안 됨으로 저장한다. `retry` 가 두 단계를 받아 처음 주소부터 다시 넣는다. 자동 로그인의 거부와 글 없이 돌아옴을 다음 방식으로 넘긴다.

**범위 외**: 웹 화면(PR11b).

## 컨텍스트

**요구사항**: REQ38, REQ39

**근거 문서**: `docs/features/browser/in-chat-login/design.md` 의 "글 없이 돌아옴", "PR11 다시 해 보기", "PR11 확인 안 됨 저장", "PR11 자동 로그인의 거부"

## 의도 메모

- 틀렸다는 화면을 본 카드 비밀번호는 원격 화면으로 마치고 감지한 값이 없을 때 저장하지 않고 다시 묻는다(스펙 REQ39 의 "틀렸다는 화면을 본 값").

## 작업 항목

### 1. RETURNED 와 REJECTED 저장

`LoginJudging` 이 넣은 칸 종류가 모두 다시 있는 `credentials` 판단을 `RETURNED` 로 본다. `LoginCards` 가 `REJECTED` 를 만난 카드 값을 `UNVERIFIED` 로 저장하거나 쥔 값을 지운다.

### 2. 다시 해 보기

`LoginApprovals.retry` 가 `REJECTED`, `RETURNED` 를 받는다. `SavedLogins.open` 에 사람의 다시 시도 인자.

### 3. 자동 로그인

`SavedLoginReason` 에 `SITE_REJECTED`, `SILENT_RETURN`. `SavedLoginFill`, `BrowserRelogin`, `ProviderRelogin` 이 두 결과를 다음 방식으로 넘기고 `UNVERIFIED` 만 `RECHECK` 로 바꾼다. 다시 로그인이 끝내 남긴 카드의 알림 줄은 `HandoffRelogins` 가 남긴다.

### 4. 테스트

`BrowserLoginsRejectedTest`(새), `BrowserReloginTest`, `SavedLoginFillTest`, `LoginApprovalsTest`.

## 검증

```bash
cd backend && ./gradlew :core:test --tests '*BrowserLoginsRejectedTest' --tests '*BrowserReloginTest' --tests '*SavedLoginFillTest' --tests '*LoginApprovalsTest' --tests '*HandoffReloginsTest' :app:test --tests '*SavedLoginsTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/app/src/test/java/com/bifos/assistant/browser/login/SavedLoginsTest.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/BrowserLogins.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/BrowserRelogin.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginApprovals.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginCards.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginEntry.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginJudging.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/ProviderRelogin.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/SavedLoginFill.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/SavedLogins.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/domain/type/SavedLoginReason.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/HandoffRelogins.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/BrowserLoginsRejectedTest.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/BrowserReloginTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginApprovalsTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/ProviderLoginsTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/SavedLoginFillTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/connector/handoff/application/HandoffReloginsTest.java` | 수정 |
