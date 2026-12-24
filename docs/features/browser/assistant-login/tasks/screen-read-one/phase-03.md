# Phase 03. 같은 등록 도메인의 끼워진 화면을 읽고 누른다

**Execution profile**: standard

## 목표

비서가 같은 사이트의 끼워진 화면 안의 글과 요소를 읽고, 그 번호로 누르고 글자를 넣는다. 지금은 로그인 읽기만 끼워진 화면을 본다.

**범위 외**: 다른 등록 도메인의 끼워진 화면. 결제 화면과 구매를 맡긴 탭의 끼워진 화면.

## 컨텍스트

**요구사항**: REQ2

**근거 문서**: `docs/features/browser/assistant-login/design.md` 의 "화면 읽기"

- 번호는 `f<화면 번호>e<요소 번호>` 다. 화면 번호는 그 화면의 문서 식별값(`loaderId`)에서 만든 여섯 자리까지의 수다. 화면이 새로 열리면 번호가 달라져 앞 번호가 맞지 않는다. 최상위 번호 `e<N>` 의 모양은 그대로다.
- 등록 도메인은 Chromium 이 프레임 트리에 주는 `domainAndRegistry` 로 비교한다. 비면 호스트가 같을 때만 읽는다.
- 번호의 모양을 확인하는 곳: `targets.ts`, `login-request.ts`, `agent-tools.ts`, `PageReadScript`, `McpBrowserTabCalls`, `BrowserServiceScreens`. `McpBrowserSimpleAuthRequestTool` 은 최상위 번호만 받는 그대로 둔다.
- 비서의 누르기 전에 `LoginScreenGuard` 가 요소 번호를 로그인 읽기에 넘긴다. 로그인 읽기가 끼워진 화면의 번호를 모르면 읽기 전체가 거절된다.
- 로그인 요약은 끼워진 화면을 5개, 화면마다 요소를 60개까지 담는다. 비서의 읽기도 같은 규칙으로 고른 앞의 5개만 읽는다. 누를 요소가 60개에서 밀리면 꼭 담는다.

## 의도 메모

- 최상위나 같은 사이트의 끼워진 화면 하나라도 결제, 주문, 이체, 인증 신호가 있거나 구매를 맡긴 탭이면 합치지 않는다. 바깥에 이체 금액이 있고 안쪽에 "확인" 만 있는 화면을 나눠 판정하면 잠겨야 할 단추가 열린다. 맡긴 여부는 요청의 원래 값으로 본다.
- 끼워진 화면의 요소에서는 이동(`free_click`), 펼치기, 넓힌 누르기, 위임의 표시를 뺀다. 이동은 최상위 문서를 옮기는 동작이고, 나머지는 최상위 문서만 보고 정한 완화다.
- 끼워진 화면의 입력 칸 값은 주지 않고 `value_withheld` 와 `value_present` 만 준다. 값을 줘도 되는지 보는 판정은 최상위 화면만 본다.
- 끼워진 화면의 요소는 상한 150개와 별도로 50개까지 더한다. 최상위 목록에서 요소를 밀어내지 않는다.
- 누를 때는 그 화면의 문서 시각, 종류, 이름, 같은 이름의 수를 선택자 엔진이 다시 대조한다. 대상 줄의 대조(`targets.ts`)는 지금처럼 목록 전체로 세고, 엔진에 넘기는 수는 그 화면 안에서 센다.

## 작업 항목

### 1. `browser-image/service/frames.ts` 신규

읽을 화면을 고르고, 화면마다 읽기 식을 돌려 번호를 붙여 합친다. 화면 안에서 눌리는 요소라도 바깥 문서에서 그 자리가 덮였거나 접혔으면 `blockOf` 로 다시 보고 `pressable` 을 거짓으로 바꾼다.

### 2. 읽기와 조작

`screenshot.ts` 의 읽기와 `acts.ts` 의 `read` 가 `frames.ts` 를 쓴다. `acts.ts` 는 번호의 화면에서 누르기, 초점, 고르기를 한다. `login-page.ts` 는 번호를 그 화면에만 넘기고, `LoginReads` 는 그 요소를 요약에 꼭 담는다.

### 3. 이 phase 를 검증하는 `browser-image/tests/frames.test.ts`

같은 등록 도메인의 끼워진 화면을 읽고 누르는 것, 다른 등록 도메인은 읽지 않는 것, 번호가 겹치지 않는 것, 끼워진 화면을 덮은 팝업, 그 화면이 새로 열린 뒤 앞 번호를 거절하는 것, 바깥이 이체 화면이고 안쪽에 "확인" 만 있을 때 합치지 않는 것, 양쪽에 같은 이름의 단추가 있을 때 고른 쪽만 눌리는 것을 본다.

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
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginReads.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/service/application/BrowserServiceScreens.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/presentation/McpBrowserTabCalls.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/application/PageReadScriptTest.java` | 수정 |
