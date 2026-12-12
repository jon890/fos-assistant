# Phase 02. 누르기를 접고 서버가 뒤에서 따라간다

**Execution profile**: standard

## 목표

카드의 누르기 입구가 값을 넣거나 누른 뒤 `WORKING` 을 돌려주고, `LoginCardFollow` 가 1초마다 그 기록을 판단해 끝이면 저장하고 사람이 할 단계면 다시 펼친다. 포트 `LoginCardSignals` 의 구현이 알림, 알림 줄, 끝의 닫기를 한다. `WORKING` 동안 로그인 탭의 브라우저 확인 창을 받는다.

**범위 외**: 글 없이 돌아옴과 저장, 다시 해 보기(phase 03).

## 컨텍스트

**요구사항**: REQ37, REQ38

**근거 문서**: `docs/features/browser/in-chat-login/design.md` 의 "PR11 접힌 줄과 서버 단계", "오류 창의 글을 모은다"

## 의도 메모

- 따라가기는 지금 `viewTab` 을 함수로 받아 같은 코드로 판단한다. `BrowserLogins` 와 서로 의존하지 않게 하려는 것이다.
- 누른 뒤의 판단 실패는 승인 패널 없는 `SETTLED` 다. 누르기 차례가 0 인 처음 화면의 실패는 `UNKNOWN` 이다.

## 작업 항목

### 1. 진행 기록과 입구

`LoginEntry` 에 누른 종류, 받은 때, 누르기 차례. `BrowserLogins.submit`, `ProviderLogins.method`, `LoginApprovals.action` 이 누른 뒤 `WORKING` 을 돌려주고 따라가기를 시작한다. 누른 종류가 있는 동안 다른 입구는 `BROWSER_LOGIN_BUSY` 다.

### 2. 따라가기와 포트

새 `LoginCardFollow`, 포트 `LoginCardSignals`, 구현은 `HandoffLogins` 가 맡는다. application 직하 클래스 상한(30) 때문에 먼저 `BrowserLoginWork` 를 `BrowserLoginDriver` 로 옮기는 이동만의 커밋을 둔다. 순환 의존은 `@Lazy` 로 끊는다.

### 3. 브라우저 확인 창

`LoginSubmitWatch` 가 같은 길로 `Page.javascriptDialogOpening` 을 받아 alert 은 닫고 글을 두며 confirm 은 사람 화면으로 본다. `BrowserLoginDriver` 의 화면 안정 기다림이 닫지 않은 창을 보면 끝낸다.

### 4. 테스트

`LoginCardFollowTest`, `LoginDialogsTest`, `HandoffLoginSignalsTest`(모두 새, 확인 창은 `LoginSubmitWatch` 를 본다), `BrowserLoginsTest`.

## 검증

```bash
cd backend && ./gradlew :core:test --tests '*LoginCardFollowTest' --tests '*LoginDialogsTest' --tests '*HandoffLoginSignalsTest' --tests '*BrowserLoginsTest' --tests '*LoginApprovalsTest' --tests '*ProviderLoginsTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/AccountPicks.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/BrowserLoginDriver.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/BrowserLogins.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginApprovals.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginCardFollow.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginEntry.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginJudging.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginSubmitWatch.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginTabCleanup.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/ProviderLogins.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/ProviderSteps.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/SavedLoginFill.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/dto/LoginCardState.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/dto/LoginCardTick.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/port/LoginCardSignals.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/domain/LoginScreenDigest.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/action/application/HandoffOpenings.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/HandoffLogins.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/BrowserLoginDriverTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/BrowserLoginsTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/BrowserLoginsUnjudgedTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/CardFollows.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginApprovalsTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginCardFollowTest.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginDialogsTest.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginJudgingTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/ProviderLoginsTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/connector/handoff/application/HandoffLoginSignalsTest.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/connector/handoff/application/HandoffLoginsTest.java` | 수정 |
