# Phase 02. 고른 단추 누르기와 계정 로그인 탭 따라가기

**Execution profile**: standard

## 목표

`POST .../login/method` 가 로그인 탭에서 같은 글의 단추를 누르고, 그 탭이 연 팝업과 새 탭(`openerId`) 또는 다른 등록 도메인으로 옮겨 간 같은 탭을 계정 로그인 탭으로 따라가 저장값이나 카드 칸으로 넣은 뒤, 계정 단계의 끝과 사이트로 돌아온 것을 함께 보아 끝낸다.

**범위 외**: 방식 기록과 기억한 방식의 다시 로그인(PR7b).

## 컨텍스트

**요구사항**: REQ20

**근거 문서**: `docs/features/browser/in-chat-login/design.md` 의 "PR7 고른 단추와 새 탭, 팝업", 설계 DECISION27, DECISION28, 스펙 DECISION58

- 진행 기록은 `BrowserLogins`(`LoginEntry`)가 갖는다. 승인 단추의 `LoginApprovals` 처럼 새 부품 `ProviderLogins` 가 기록의 잠금을 잡고 쓴다.
- CDP 는 `CdpConnector` 에 브라우저 수준 사건 연결 `connectBrowser` 를 더한다. 구현은 `WebSocketCdpConnector`, 대역은 `FakeCdp`.
- 에이전트 도구의 가림은 `BrowserTabControl.blocked` 이다. 로그인 잠금이 있으면 연 탭을 따라 지킬 탭에 닿는 탭도 가린다.
- 저장값 넣기는 `SavedLoginFill` 에 계정 사이트 줄의 시도를 세는 길을 더한다. 넣기 전 확인이 걸려도 `BLOCKED` 를 기록하지 않는다.

## 의도 메모

- `BrowserLogins`(500줄)와 `BrowserLoginDriver`(487줄)는 파일 길이 상한(500줄)에 닿아, 새 동작은 `ProviderLogins` 와 `LoginCards` 같은 새 파일에 둔다.

- 사건 연결은 `method` 요청 안에서만 연다. 넣은 뒤의 끝 기다림은 탭 목록과 판정 읽기로 본다(계정 단계는 이미 적혔다).
- 팝업이 닫히면 운전기의 기다림이 상한까지 가지 않게, 연결이 끊긴 탭의 기다림은 바로 끝낸다.

## 작업 항목

### 1. `CdpConnector.connectBrowser`, `WebSocketCdpConnector`, `FakeCdp`

### 2. `ProviderLogins.method`

설계 1~7 단계, "계정 쪽이 이미 로그인돼 있을 때", "끝" 의 두 조건, 팝업을 지킬 탭에 넣기, 끝나거나 카드가 닫히면 팝업도 칸을 비우고 닫기.

### 3. 계정 로그인 탭에 넣기

카드 `POST` 와 `GET` 이 계정 로그인 탭이 있으면 그 탭을 다룬다. 넣기 전 새로 고침, 저장값의 `login_host` 일 때만 넣기, 카카오 줄의 시도 세기와 상한, 받은 값은 계정 사이트 줄에 저장.

### 4. 다시 요청의 단추 다시 누르기, 입구와 웹 라우트

`LoginApprovals.restart` 가 간편 로그인으로 들어간 기록이면 팝업을 닫고 같은 글의 단추를 다시 누른다. `ConnectorHandoffController` 의 `login/method`(1KB), `HandoffLogins.method`, 웹 `login/[step]` 의 `method` 본문 `{name, label}`, `use-login-card.ts` 의 `chooseProvider`.

### 5. 테스트

`ProviderLoginsTest`(가짜 CDP 사건: 팝업, 같은 탭 이동, 1초 안에 닫힌 팝업, 다른 탭이 연 탭, 끼워진 화면의 문서 요청, 이미 누른 기록, 끝 조건), `BrowserTabControlTest`(연 탭 따라 가림), `SavedLoginFillTest`(계정 줄 시도와 상한, `BLOCKED` 없음), `ConnectorHandoffLoginControllerTest`(본문 모양), 웹 라우트 테스트, `web/test/browser/provider-targets.spec.ts`(실제 Chromium 의 `openerId` 와 `Target` 사건).

## 검증

```bash
cd backend && ./gradlew test --tests '*ProviderLoginsTest' --tests '*BrowserTabControlTest' --tests '*SavedLoginFillTest' --tests '*ConnectorHandoffLoginControllerTest' --tests '*LoginApprovalsTest' --tests '*BrowserLoginsTest'
cd web && pnpm exec playwright test test/browser/provider-targets.spec.ts test/browser/login-card.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/browser/domain/CdpConnector.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/infra/WebSocketCdpConnector.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/application/BrowserTabControl.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/ProviderLogins.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/LoginEntry.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/BrowserLogins.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/BrowserLoginDriver.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/SavedLoginFill.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/LoginApprovals.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/HandoffLogins.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/presentation/ConnectorHandoffController.java` | 수정 |
| `web/src/app/api/chat/conversations/[conversationId]/handoffs/[handoffId]/login/[step]/route.ts` | 수정 |
| `web/src/components/chat/use-login-card.ts` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/LoginCards.java` | 신규 (파일 길이 상한 때문에 `BrowserLogins` 의 카드 상태 만들기를 옮긴다) |
| `backend/src/test/java/com/bifos/assistant/browser/application/FakeCdp.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/browser/login/application/ProviderLoginsTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/browser/application/BrowserTabControlTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/browser/login/application/SavedLoginFillTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/handoff/presentation/ConnectorHandoffLoginControllerTest.java` | 수정 |
| `web/test/browser/provider-targets.spec.ts` | 신규 |
