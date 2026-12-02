# Phase 02. 로그인 잠금과 중계 닫기

**Execution profile**: standard

## 목표

Control Plane 이 로그인 칸에 넣는 동안 그 브라우저의 플러그인 중계를 모두 닫고 새 연결을 거절하는 잠금(`BrowserLoginHold`)을 만든다.

**범위 외**: 잠금을 잡는 쪽(운전기, phase 3).

## 컨텍스트

**요구사항**: REQ7

**근거 문서**: `docs/features/browser/in-chat-login/design.md` 의 「PR1 로그인 탭과 잠금」, 설계 DECISION5, [ADR-20261116 / browser-lock](../../../../../adr/ADR-20261116-browser-lock.md)

- 사람 잠금(`browser/application/BrowserHumanHold.java`)이 열린 중계 연결을 `watch` 로 등록받아 회수할 때 닫는다. 로그인 잠금은 같은 등록을 써서 닫는다.
- 중계 판정은 `BrowserGateway.open`, `watchHuman`, WebSocket 은 `BrowserGatewayHandshake`, `BrowserGatewaySocket` 이 한다.
- 플러그인은 423 과 close code 4423 을 사람 잠금으로 읽는다(`hermes/connectors/README.md`). 로그인 잠금은 사람 잠금으로 읽히지 않게 HTTP 409 `BROWSER_LOGIN_BUSY`, WebSocket close `1013 / login_busy` 다.

## 의도 메모

- `BrowserLoginHold` 는 설계 표에서 `browser.login` 에 있지만, 중계(`browser` 루트)가 판정에 써야 하고 `browser.login` 이 루트를 쓰므로 루트 `browser.application` 에 둔다. 설계 문서의 책임 표를 함께 고친다.
- 잠금은 사용자 번호마다 센다(카드 둘이 같은 브라우저에서 겹칠 수 있다). 마지막 핸들을 닫을 때 풀린다.

## 작업 항목

### 1. `browser/application/BrowserLoginHold.java`

`hold(userId, browserId)` → 핸들. 잡는 순간 `BrowserHumanHold` 에 등록된 그 브라우저의 중계 연결을 모두 닫는다(`BrowserHumanHold.kick` 을 패키지 안에서 쓸 수 있게 연다). `held(userId)`.

### 2. 중계

- `BrowserGateway.open`: 로그인 잠금이면 `BROWSER_LOGIN_BUSY`. `watchHuman`: 로그인 잠금이면 바로 닫는다.
- `BrowserGatewayHandshake`: `BROWSER_LOGIN_BUSY` 면 받은 뒤 `1013 / login_busy` 로 닫을 표시를 둔다. `BrowserGatewaySocket` 이 그 표시로 닫는다. 열린 연결은 잠금이 닫을 때 `1013 / login_busy` 다.
- `shared/error/ErrorCode.java`: `BROWSER_LOGIN_BUSY(HttpStatus.CONFLICT)`. `BrowserGatewayStatus` 가 409 로 옮기는지 본다.

### 3. 테스트

- `backend/src/test/java/com/bifos/assistant/browser/application/BrowserLoginHoldTest.java`: 잡으면 등록한 닫기 함수가 모두 불리고, 핸들을 닫으면 풀린다.
- `BrowserGatewayTest`, `BrowserGatewayHandshakeTest`: 잠금 동안 `open` 은 `BROWSER_LOGIN_BUSY`, handshake 는 닫을 표시.

## 검증

```bash
cd backend && ./gradlew test --tests 'com.bifos.assistant.browser.application.BrowserLoginHoldTest' --tests 'com.bifos.assistant.browser.application.BrowserGatewayTest' --tests 'com.bifos.assistant.browser.presentation.BrowserGateway*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/browser/application/BrowserLoginHold.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/application/BrowserHumanHold.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/application/BrowserGateway.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/presentation/BrowserGatewayHandshake.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/presentation/BrowserGatewaySocket.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/shared/error/ErrorCode.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/browser/application/BrowserLoginHoldTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/browser/application/BrowserGatewayTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/browser/presentation/BrowserGatewayHandshakeTest.java` | 수정 |
