# Phase 03. 비밀값 꺼내기를 작업 기록에 남기고 사용 기록의 90일 자르기를 없앤다

**Execution profile**: standard

## 목표

저장한 로그인과 플러그인 연결 값을 풀기 직전에 값 없는 작업 기록 한 줄을 남기고, 남기지 못하면 풀지 않는다. 저장한 로그인 사용 기록은 90일로 자르지 않는다.

**범위 외**: 연결 확인(`ConnectorVerifier`)과 붙이기 설치(`ConnectorBindingInstalls`)의 값 열기. 설계가 기록하지 않기로 했다.

## 컨텍스트

**요구사항**: REQ12, REQ13

**근거 문서**: `docs/features/agent/open-agent-tools/design.md` 의 쓰기 계약 표의 저장한 로그인, 연결 값 두 행과 "바꾸는 길" 의 90일 줄, `docs/adr/ADR-20261201-saved-login.md`

- `browser` 는 `worklog` 위라 `WorkLogWriter` 를 부를 수 있지만 `orchestration` 의 `WorkLogContexts` 는 부르지 못한다. 그래서 다시 로그인을 부르는 쪽(`connector`)이 맥락을 만들어 넘긴다.

## 작업 항목

### 1. 저장한 로그인

- `BrowserRelogin.attempt(userId, tab, WorkLogContext)`: 실행 번호는 맥락에서 읽는다. 부르는 쪽(`BrowserLoginRequester`, `HandoffRelogins`, `CheckoutRelogins`)은 `WorkLogContexts.of(userId, executionId)` 로 만든다.
- `SavedLoginFill.fillAll` 이 처음 값을 풀기 직전에 한 번 기록한다(키 `secret:login:` 과 새 UUID, 종류 `SECRET`, 대상은 사이트, 요약 "OO 의 저장한 로그인을 꺼냈다"). 기록이 실패하면 풀지 않고 던진다. 끝나면 `DONE` 이나 `FAILED` 로 채운다. 카드 경로(`card`, `provider`)는 실행 없는 맥락이다.
- `SavedLogins.list` 가 아이디를 풀기 전에 요청마다 한 줄을 남긴다. 실패하면 아이디를 빈 글로 보인다.
- `SavedLoginHistory` 의 `KEEP` 자르기를 없앤다. 시도 시각의 1시간 창은 남긴다.

### 2. 플러그인 연결 값

- `ConnectorCredentials.redeem`: 읽기 전용 트랜잭션을 풀고, `secrets.open` 직전에 기록한다(키 `secret:connector:` 와 표식의 해시, 맥락은 표식의 실행). 실패하면 `KEY_UNAVAILABLE` 로 거절한다. 값을 돌려줄 때 `DONE`, 풀지 못하면 `FAILED`.
- `ConnectorBindingValues.forBinding`: 실행 없는 맥락(연결의 사용자), 키 `secret:binding:` 과 새 UUID, 요약 "플러그인 호출에 연결 값을 넣었다". 실패하면 값 없이 보낸다.

### 3. 문서

기능 README 의 "작업 기록", `docs/features/browser/in-chat-login/README.md` 의 사용 기록 절, `backend/docs/data-schema.md` 의 `browser_saved_login.history`, ADR-20261201 / saved-login 개정 줄의 "아직 구현하지 않았다" 를 고친다.

### 4. 테스트

`SavedLoginHistoryTest`, `SavedLoginsTest`(90일 지나도 남음, 목록이 줄을 남김), `BrowserReloginTest`(꺼내기 한 번에 줄 하나, 기록 실패면 풀지 않음), `ConnectorCredentialsTest`(기록 실패 거절), `ConnectorSecretsRegistrationTest`(실행 밖 연결 값 넣기의 줄).

## 검증

```bash
cd backend && ./gradlew test --tests '*SavedLogin*' --tests '*Relogin*' --tests '*ConnectorCredentials*' --tests '*ConnectorSecretsRegistration*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/browser/login/` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/secret/application/` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/BrowserLoginRequester.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/WorkLogContexts.java` | 수정 |
| `docs/features/agent/open-agent-tools/README.md` | 수정 |
| `docs/features/browser/in-chat-login/README.md` | 수정 |
| `docs/adr/ADR-20261201-saved-login.md` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
| `backend/src/test/java/com/bifos/assistant/browser/login/SavedLoginHistoryTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/browser/login/SavedLoginsTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/browser/login/application/BrowserReloginTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/browser/login/application/SavedLoginFillTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorCredentialsTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorSecretsRegistrationTest.java` | 수정 |
