# Phase 03. 로그인 운전기

**Execution profile**: standard

## 목표

멈춘 탭의 주소로 Control Plane 이 새 로그인 탭을 열고, 판정한 단계가 맞을 때만 받은 값을 칸에 넣어 제출한 뒤 단계가 바뀔 때까지 기다리는 `BrowserLoginDriver` 를 만든다.

**범위 외**: 값을 어디에 두고 언제 지우는지(진행 기록, phase 4), 저장한 값으로 다시 로그인(PR3).

## 컨텍스트

**요구사항**: REQ2, REQ7, REQ8

**근거 문서**: `docs/features/browser/in-chat-login/design.md` 의 「PR1 로그인 탭과 잠금」, 「PR1 카드 API」 의 `POST` 순서 3~6, 설계 DECISION4, DECISION5, DECISION20

- CDP 를 쓰는 방식은 `browser/application/BrowserPageActs.java`(연결, `Input.insertText`, 사람 잠금 감시)와 `BrowserTabControl`(목록, 막는 사이트 판정 `BrowserSiteBlocks.loginForUser`, 공개 웹 주소 `requireWebAddress`)을 따른다.
- 로그인 탭은 진행 동안 `BrowserAgentTabs.hold` 로 쥐어 에이전트 도구의 목록, 읽기, 사진, 조작과 중계의 닫기에서 빠진다.
- 값은 바이트로 받고 `Input.insertText` 인자를 만들 때만 글로 바꾼다. 예외 메시지와 로그에 값, 주소, 화면 글을 넣지 않는다.

## 의도 메모

- 넣기 직전에 식을 다시 돌려 최상위 주소가 `https` 이고 호스트가 로그인 호스트와 같고 `loginBlocked` 가 아니며 비밀번호 칸이 하나인지 본다(REQ8).
- 제출 뒤에는 15초 상한 안에서 0.5초마다 판정한다. 같은 단계, 같은 문서면 기다린다. `SETTLED` 는 같은 상태가 3초 이어질 때만이다.
- 성공 밖으로 끝나면(`WRONG`, `UNKNOWN`, CDP 실패) 입력한 문서가 남아 있으면 넣은 칸을 비운다.

## 작업 항목

### 1. `browser/login/application/BrowserLoginDriver.java`

- `open(userId, stuckTab)`: 사람 잠금이면 `BROWSER_HUMAN_HELD`. 멈춘 탭 주소를 읽어 공개 `https` 이고 `loginBlocked` 가 아닐 때 빈 탭을 만들고 `Network.setCacheDisabled`, `Network.setBypassServiceWorker` 뒤 그 주소로 옮겨 판정한다. 결과는 로그인 탭 번호, 로그인 호스트, 판정.
- `inspect(userId, tab, progress)`: 그 탭을 판정만 한다.
- `fill(userId, tab, progress, values)`: 로그인 잠금(`BrowserLoginHold`)과 탭 쥐기 아래 판정, 확인, 칸마다 `focus` 와 `Input.insertText`, 제출(단추 가운데 `Input.dispatchMouseEvent` 나 Enter), 단계가 바뀔 때까지 판정. 결과 `LoginForm` 과 단계.
- `close(userId, tab, clear)`: 칸을 비우고 탭을 닫는다.

### 2. `backend/src/test/java/com/bifos/assistant/browser/login/application/BrowserLoginDriverTest.java`

`browser/application/FakeCdp.java` 와 `testsupport/FakeCdpTargets.java` 를 쓴다. 다른 사이트, `http`, 넣기 직전 주소 바뀜, 비밀번호 칸 둘, 같은 등록 도메인의 다른 호스트, 막는 호스트에 넣지 않는다. 정상 제출 뒤 `DONE`, 틀림 뒤 칸 비우기, 멈춘 탭에는 `Input.insertText` 가 가지 않는다.

## 검증

```bash
cd backend && ./gradlew test --tests 'com.bifos.assistant.browser.login.application.BrowserLoginDriverTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/browser/login/application/BrowserLoginDriver.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/dto/LoginValues.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/dto/LoginAttempt.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/browser/login/application/BrowserLoginDriverTest.java` | 신규 |
