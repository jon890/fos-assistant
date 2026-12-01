# Phase 02. 카드 없는 누르기와 탭 열기·닫기

**Execution profile**: standard

## 목표

새 도구 `browser_page_click` 이 `free_click` 요소 하나를 카드 없이 누르고(링크는 `href` 로 `Page.navigate`), `browser_tab_open`·`browser_tab_close` 는 카드 없이 바로 한다.

**범위 외**: 화면 조작 카드의 단계 넓히기(phase 03).

## 컨텍스트

**요구사항**: REQ27

**근거 문서**: `docs/features/profile-browser-sync/design.md` 의 「두 번째 PR 쓰기 판정과 승인 없는 동작」, DECISION7 부터 DECISION11

- MCP 도구는 `McpBrowserTabTools`, 인자 검사와 분기는 `mcp/presentation/McpBrowserTabCalls`, 등록은 `McpController` 다.
- 먼저 살펴보기 트리 여부는 `McpController` 가 쓰는 `ProactiveCheckGuard.checkOf` 로 본다.

## 작업 항목

### 1. `BrowserPageActs.click(userId, tabId, ref)`

스위치는 부르는 쪽이 본다. 사람 잠금, 탭 찾기, 읽기, `free_click` 확인, 탭 쥐기(`BrowserAgentTabs.hold`) 뒤 링크면 `Page.navigate`(href 는 `readable` 판정을 다시 지남), 아니면 `PageReadScript.command(op: click, free)`. 결과는 `PageClickStatus`.

### 2. `BrowserTabControl.open(userId, url, start)`

`start` 가 거짓이고 꺼져 있으면 `BROWSER_STOPPED` 를 알린다. 닫기는 지금 목록에서 바로 닫는다(`closeNow`).

### 3. `McpBrowserTabTools`

`click`, 바뀐 `open`, `close`. 열기·닫기의 「대화 없음」 거절과 카드 요청을 지운다. 정의에 새 도구.

### 4. 지울 것

`BrowserTabOpenRunner`, `BrowserTabCloseRunner`, `BrowserTabRequests.requestOpen/requestClose`, 그 테스트. `ControlPlaneActions` 의 이름과 정책은 남긴다(DECISION11).

### 5. 도구 이름

`McpBrowserTabCalls.NAMES`, `WithheldToolContent.BROWSER_TOOLS`, `web/src/lib/tool-kind.ts`, `web/src/lib/tool-label.ts`.

### 6. 테스트

`McpBrowserTabToolsTest` 에 카드 없는 누르기·`needs_approval`·사람 몫 거절, 열기·닫기 바로 실행과 살펴보기 트리의 `browser_stopped` 를, `BrowserPageActsTest` 에 링크를 누르면 `Page.navigate` 만 보내는 사례를 더한다. 지운 실행기의 테스트(`BrowserTabRunnerTest`)는 지운다.

## 검증

```bash
cd backend && ./gradlew test --tests 'com.bifos.assistant.mcp.McpBrowserTabToolsTest' --tests 'com.bifos.assistant.browser.application.BrowserPageActsTest' --tests 'com.bifos.assistant.browser.application.BrowserTabControlTest'
cd web && pnpm exec vitest run test/unit/tool-label.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/browser/application/BrowserPageActs.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/application/BrowserTabControl.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpBrowserTabTools.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/presentation/McpBrowserTabCalls.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/presentation/McpController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/port/BrowserTabRequests.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/BrowserTabRequester.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/BrowserTabOpenRunner.java` | 삭제 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/BrowserTabCloseRunner.java` | 삭제 |
| `backend/src/main/java/com/bifos/assistant/runtime/domain/WithheldToolContent.java` | 수정 |
| `web/src/lib/tool-kind.ts` | 수정 |
| `web/src/lib/tool-label.ts` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/McpBrowserTabToolsTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/browser/application/BrowserPageActsTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/action/application/BrowserTabRunnerTest.java` | 삭제 |
| `backend/src/test/java/com/bifos/assistant/connector/action/application/BrowserTabRequesterTest.java` | 수정 |
| `web/test/unit/tool-label.test.ts` | 수정 |
