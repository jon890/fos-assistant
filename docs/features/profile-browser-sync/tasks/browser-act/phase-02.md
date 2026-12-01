# Phase 02. 카드 없는 누르기와 탭 열기·닫기

**Execution profile**: standard

## 목표

새 도구 `browser_page_click` 이 `free_click` 요소 하나를 카드 없이 누르고(링크는 `href` 로 `Page.navigate`), `browser_tab_open`·`browser_tab_close` 는 카드 없이 바로 한다.

**범위 외**: 화면 조작 카드의 단계 넓히기(phase 03).

## 컨텍스트

**요구사항**: REQ27

**근거 문서**: `docs/features/profile-browser-sync/design.md` 의 「두 번째 PR 쓰기 판정과 승인 없는 동작」, DECISION7 부터 DECISION11

- MCP 도구는 `McpBrowserTabTools`, 인자 검사와 분기는 `mcp/presentation/McpBrowserTabCalls`, 등록은 `McpController` 다.
- 먼저 살펴보기 트리 여부는 `McpBrowserTabTools` 가 `ProactiveCheckGuard.isCheckTree(caller.originExecution())` 를 직접 받아 본다(`McpFollowUpTools` 와 같은 방식). `McpController` 는 브라우저 도구의 살펴보기 검사를 지금처럼 건너뛴다. `McpController.java` 는 파일 길이 상한(500줄)에 닿아 줄을 늘리지 않는다.

## 작업 항목

### 1. `BrowserPageActs.click(userId, tabId, ref)`

스위치는 부르는 쪽이 본다. 사람 잠금, 탭 찾기, 읽기, `free_click` 확인, 탭 쥐기(`BrowserAgentTabs.hold`) 뒤 링크면 `Page.navigate`(href 는 `readable` 판정을 다시 지남), 아니면 `PageReadScript.command(op: click, free)`. 결과는 `PageClickStatus`.

### 2. `BrowserTabControl.open(userId, url, start)`

`start` 가 거짓이고 꺼져 있으면 `BROWSER_STOPPED` 를 알린다. 닫기는 지금 목록에서 바로 닫는다(`closeNow`).

### 3. `McpBrowserTabTools`

`click`, 바뀐 `open`, `close`. 열기·닫기의 「대화 없음」 거절과 카드 요청을 지운다. 정의에 새 도구를 더하고, 클래스 주석과 열기·닫기 도구 설명(「이 도구는 열지 않는다」)을 바로 하는 동작으로 고친다.

### 4. 지울 것

`BrowserTabOpenRunner`, `BrowserTabCloseRunner`, `BrowserTabRequests.requestOpen/requestClose`, 그 테스트. `ControlPlaneActions` 의 이름과 정책은 남긴다(DECISION11).

### 5. 도구 이름

`McpBrowserTabCalls.NAMES`, `WithheldToolContent.BROWSER_TOOLS`, `web/src/lib/tool-kind.ts`, `web/src/lib/tool-label.ts`.

### 6. 테스트

`McpBrowserTabToolsTest` 에 카드 없는 누르기, `needs_approval`·사람 몫 거절, 막는 사이트(`blocked_site`)·쥔 탭(`unknown_tab`)·사람 잠금(`human_held`)·스위치 꺼짐 거절(거절 때 카드 요청과 누르기를 부르지 않음), 열기·닫기 바로 실행, 살펴보기 트리의 `browser_stopped`, 도구 줄에 사이트 이름만 남는 것(`BrowserToolSites`)을 더한다. `BrowserPageActsTest` 에 링크를 누르면 요소 `click` 식 없이 `Page.navigate` 하나만 보내는 사례를 더한다. 설계는 이 확인을 브라우저 테스트로 정했지만, 서버가 클릭 식을 부르지 않는다는 것은 가짜 CDP 가 보낸 명령을 그대로 보아 더 직접 증명된다. 클릭 처리(`data-method`, `onclick`)가 돌지 않는 것은 CDP `Page.navigate` 의 동작이다. 지운 실행기의 테스트(`BrowserTabRunnerTest`)의 `HELD`, `SWITCHED_OFF` 사례는 `BrowserPageActRunnerTest` 로 옮긴다. `BrowserTabRunners` 의 닫기 전용 `refs` 와 지운 클래스를 가리키는 주석을 정리한다.

## 검증

```bash
cd backend && ./gradlew test --tests 'com.bifos.assistant.mcp.McpBrowserTabToolsTest' --tests 'com.bifos.assistant.browser.application.BrowserPageActsTest' --tests 'com.bifos.assistant.browser.application.BrowserTabControlTest'
cd web && pnpm exec vitest run test/unit/tool-label.test.ts test/unit/tool-kind.test.ts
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
