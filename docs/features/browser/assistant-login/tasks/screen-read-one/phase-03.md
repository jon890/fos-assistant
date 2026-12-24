# Phase 03. 같은 등록 도메인의 끼워진 화면을 읽고 누른다

**Execution profile**: standard

## 목표

비서가 같은 사이트의 끼워진 화면 안의 글과 요소를 읽고, 그 번호로 누르고 글자를 넣는다. 지금은 로그인 읽기만 끼워진 화면을 본다.

**범위 외**: 다른 등록 도메인의 끼워진 화면. 결제 화면과 구매를 맡긴 탭의 끼워진 화면.

## 컨텍스트

**요구사항**: REQ2

**근거 문서**: `docs/features/browser/assistant-login/design.md` 의 "화면 읽기"

- 번호는 `f<화면 순번>e<요소 번호>` 다. 화면 순번은 `Page.getFrameTree` 를 깊이 우선으로 센 차례이고 최상위는 붙이지 않는다. 지금 번호 `e<N>` 의 모양은 그대로다.
- 등록 도메인은 Chromium 이 프레임 트리에 주는 `domainAndRegistry` 로 비교한다. 비면 호스트가 같을 때만 읽는다.
- 번호의 모양을 확인하는 곳: `targets.ts`, `login-request.ts`, `agent-tools.ts`, `PageReadScript`, `McpBrowserTabCalls`, `BrowserServiceScreens`. `McpBrowserSimpleAuthRequestTool` 은 최상위 번호만 받는 그대로 둔다.
- 비서의 누르기 전에 `LoginScreenGuard` 가 요소 번호를 로그인 읽기에 넘긴다. 로그인 읽기가 끼워진 화면의 번호를 모르면 읽기 전체가 거절된다.

## 의도 메모

- 결제 화면이나 구매를 맡긴 탭이면 끼워진 화면을 합치지 않는다. 지금 결제 판단의 입력과 구매의 요소 대조를 그대로 둔다.
- 끼워진 화면의 입력 칸 값은 주지 않고 `value_withheld` 로 둔다. 값을 줘도 되는지 보는 판정은 최상위 화면만 본다.
- 화면마다 `payment_screen` 을 따로 판정해 그 화면의 요소만 잠근다. 최상위의 판정은 바꾸지 않는다.
- 끼워진 화면의 요소는 상한 150개와 별도로 50개까지 더한다. 최상위 목록에서 요소를 밀어내지 않는다.
- 누를 때는 그 화면의 문서 시각과 이름을 선택자 엔진이 다시 대조한다. 화면이 새로 열렸으면 누르지 않는다.

## 작업 항목

### 1. `browser-image/service/frames.ts` 신규

읽을 화면을 고르고, 화면마다 읽기 식을 돌려 번호를 붙여 합친다. 화면 안에서 눌리는 요소라도 바깥 문서에서 그 자리가 덮였거나 접혔으면 `blockOf` 로 다시 보고 `pressable` 을 거짓으로 바꾼다.

### 2. 읽기와 조작

`screenshot.ts` 의 읽기와 `acts.ts` 의 `read` 가 `frames.ts` 를 쓴다. `acts.ts` 는 번호의 화면에서 누르기, 초점, 고르기를 한다. 같은 이름의 수는 같은 화면 안에서 센다.

### 3. 이 phase 를 검증하는 `browser-image/tests/frames.test.ts`

같은 등록 도메인의 끼워진 화면을 읽고 누르는 것, 다른 등록 도메인은 읽지 않는 것, 번호가 겹치지 않는 것, 끼워진 화면을 덮은 팝업, 그 화면이 새로 열린 뒤 앞 번호를 거절하는 것, 결제 화면에서는 합치지 않는 것을 본다.

## 검증

```bash
node --test browser-image/tests/frames.test.ts browser-image/tests/acts.test.ts browser-image/tests/covered.test.ts browser-image/tests/login.test.ts
cd backend && ./gradlew :core:test --tests '*PageReadScriptTest' --tests '*BrowserPageActsTest' --tests '*BrowserServiceScreens*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `browser-image/service/frames.ts` | 신규 |
| `browser-image/tests/frames.test.ts` | 신규 |
| `browser-image/service/read-values.ts` | 수정 |
| `browser-image/service/screenshot.ts` | 수정 |
| `browser-image/service/acts.ts` | 수정 |
| `browser-image/service/targets.ts` | 수정 |
| `browser-image/service/login-request.ts` | 수정 |
| `browser-image/service/login-page.ts` | 수정 |
| `browser-image/service/agent-tools.ts` | 수정 |
| `.github/workflows/browser-image.yml` | 수정 |
| `backend/core/src/main/resources/mcp/browser-tools.json` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/PageReadScript.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/service/application/BrowserServiceScreens.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/presentation/McpBrowserTabCalls.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/application/PageReadScriptTest.java` | 수정 |
