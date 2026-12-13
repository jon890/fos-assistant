# Phase 04. 원격 화면을 넘기기 전에 켜기와 "다 했어요" 뒤 유지 질문

**Execution profile**: standard

## 목표

원격 화면을 여는 `BrowserLogins.screen` 이 카드가 보인 판단의 `keep` 을 넘기기 전에 켜고, 제출 감지가 그 요소의 켜짐을 값과 함께 받아 참일 때만 켠 사이트로 남기며, "다 했어요" 가 남은 유지 질문을 누른다.

**범위 외**: 켠 사실을 실행 사건으로 적기(phase 05).

## 컨텍스트

**요구사항**: REQ4, REQ7

**근거 문서**: `docs/features/browser/login-keep/design.md` 의 "원격 화면", "유지 누르기의 확인 창" 의 원격 화면 길과 "누르기 응답 기다림", 설계 DECISION5, DECISION14

- `BrowserLogins.screen`(`backend/core/src/main/java/com/bifos/assistant/browser/login/application/BrowserLogins.java`)은 카드 흐름의 창 받기를 멈춘(`entry.stopDialogs()`) 뒤 제출 감지(`watcher.watch`)를 건다. 이 멈춤은 바꾸지 않는다.
- 제출 감지 식은 `backend/core/src/main/resources/browser/login-form.js` 의 `watch` 이고 격리 공간 `fos-login-watch` 에서 돈다. DOM 속성은 실행 공간 사이에서 보이므로 `data-fos-keep` 을 읽을 수 있다. 값은 `LoginValues.read`(`application/dto/LoginValues.java`)가 읽는다.
- 원격 화면이 붙을 때 그 탭에 떠 있는 창을 다시 받아 사람에게 보인다(`docs/features/browser/handoff-screen/design.md` 의 "원격 탭의 확인 창은 그 탭에 남고").

## 의도 메모

- 화면을 넘기려고 판단을 새로 부르지 않는다. 카드가 보인 판단(`entry.shown`)이 `credentials`, `wrong`, `rejected` 이고 `keep` 이 있을 때만 켠다. 판단 없는 기본 칸 카드와 `human` 판단은 켜지 않는다.
- 원격 화면 길도 서버 길처럼 창을 닫고 취소한 뒤 켜짐을 다시 읽는다(코디네이터 결정 2026-12-13). 실제 Chromium 에서 창이 뜬 뒤 붙은 연결은 그 창을 받지 못해 원격 화면의 사람이 볼 수 없었다. 설계 DECISION14 를 개정한다.

## 작업 항목

### 1. `BrowserLoginDriver.keep` 의 원격 화면 길

`keepBeforeScreen` 을 더한다. 서버 길의 `keep` 으로 켜고, 켠 경우에만 `LoginScreenScript.markKeep` 으로 `data-fos-keep` 을 남긴다. 표시를 남기지 못하면 켜지 않은 것으로 본다.

### 2. `BrowserLogins.screen`

로그인 탭을 열고 제출 감지를 건 뒤, 위 조건이면 `driver.keep(...)` 을 원격 화면 길로 부른다. 판단이 멈춘 탭의 것이면 서명으로 옮기고, 옮기지 못하면 켜지 않는다. 예외는 잡아 켜지 않은 것으로 보고 화면을 넘긴다.

### 3. 제출 감지의 켜짐

- `login-form.js` 의 `watch` 가 문서에 `data-fos-keep` 요소가 있으면 주소 다음 줄에 `keep:1` 이나 `keep:0` 을 붙인다. 값 JSON 은 그대로 둔다.
- `LoginSubmitWatch` 가 그 줄을 값 아닌 표시로 읽어 `LoginValues.withKeep` 으로 붙인다(값 바이트와 섞지 않는다). `LoginEntry.capture` 가 받은 켜짐을 둔다(`keptByScreen`, 잠금 없이 사건 스레드가 쓰므로 `volatile`).
- `BrowserLogins.finish` 에서 그 켜짐이 참일 때만 `keptSites` 에 로그인 사이트를 더한다.

### 4. `BrowserLogins.done`

`driver.judge` 앞에 로그인 탭을 `judging.now(...)` 로 한 번 판단한다. `KEEP_ASK` 면 서버 길로 유지 단추를 누르고(창은 서버 길 규칙대로 닫고 취소) 화면이 바뀌기를 기다린 뒤 지금 판정으로 간다. 누른 단추가 유지 질문이었으면 `keptSites` 에 더한다. 판단이 실패하면 지금처럼 판정으로 간다.

### 4-1. 원격 화면을 쥔 동안

`LoginJudging.keep` 은 `entry.watch` 가 있으면 누르지 않는다. "다 했어요" 뒤 유지 질문은 `LoginJudging.keepAskAfterScreen` 이 누른다.

### 5. 테스트

- `BrowserLoginsTest`: `credentials` 판단의 `keep` 이 있으면 화면을 넘기기 전에 누름, `human` 판단과 판단 없는 기본 칸 카드에서는 누르지 않음, 제출 감지가 받은 켜짐이 거짓이면 켠 사이트에 없음, 창이 열린 동안 마우스 응답을 돌려주지 않는 가짜 연결에서 `screen` 이 제한 안에 돌아오고 그 연결을 닫으며 켠 사이트에 더하지 않음, "다 했어요" 뒤 `KEEP_ASK` 를 누름.
- `BrowserLoginDriverTest`: `keep` 줄이 든 감지 값을 읽어 값과 켜짐을 따로 넘김.
- 실제 Chrome 합성 화면(`web/test/browser/login-keep-dialog.spec.ts`, 필수): 운영 연결(`WebSocketCdpConnector`)처럼 페이지 타깃의 `/devtools/page/<id>` WebSocket 을 직접 열어 유지 체크를 눌러 `confirm` 이 뜨게 하고, 그 WebSocket 을 닫아도 창이 떠 있고 수락되지 않았는지 본다. Chromium 을 `--remote-debugging-port` 로 띄워 타깃 주소를 얻는다. Playwright 는 dialog 리스너가 없으면 창을 자동으로 닫으므로 `page.on("dialog")` 로 붙잡아 두기만 하고 처리하지 않으며, 수락 여부는 `confirm` 의 반환값을 담은 페이지 변수로 확인한다. 새 WebSocket 이 붙어 `Page.enable` 하면 그 창을 다시 받는지, 제출 감지가 `data-fos-keep` 요소의 켜짐을 보내는지도 본다. 이 phase 의 검증 명령에서 돌린다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests 'com.bifos.assistant.browser.login.*'
cd .. && orch slot heavy -- pnpm --dir web test:browser:pure login-keep-dialog.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/BrowserLoginDriver.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/BrowserLogins.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginEntry.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginJudging.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginSubmitWatch.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginJudgingTest.java` | 수정 |
| `docs/features/browser/login-keep/design.md` | 수정 |
| `docs/features/browser/in-chat-login/design.md` | 수정 |
| `docs/adr/ADR-20261204-login-model-judgment.md` | 수정 |
| `docs/features/browser/login-keep/tasks/keep-pr1/phase-04.md` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/dto/LoginValues.java` | 수정 |
| `backend/core/src/main/resources/browser/login-form.js` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/BrowserLoginsTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/BrowserLoginDriverTest.java` | 수정 |
| `web/test/browser/login-keep-dialog.spec.ts` | 신규 |
| `web/test/browser/playwright.pure.config.ts` | 수정 |
