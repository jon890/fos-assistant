# Phase 03. 고르기, 문단 나눔, 이름 열쇠, 켜짐 상태

**Execution profile**: standard

## 목표

`browser_page_act` 단계에 `select` 가 생기고, `type` 의 `\n` 을 칸 종류마다 다르게 넣으며, 실행이 대상을 이름 열쇠로 다시 찾고, 켜고 끄는 대상의 켜짐 상태를 승인 지문에 넣는다.

**범위 외**: 승인 결과 전달(phase 04).

## 컨텍스트

**요구사항**: REQ16, REQ21, REQ25

**근거 문서**: `docs/features/profile-browser-sync/design.md` 의 「두 번째 PR 문단 나눔과 고르기」, 「두 번째 PR 한 카드 안에서 화면 구성이 바뀔 때」, DECISION12 부터 DECISION14, DECISION23

## 작업 항목

### 1. `PageStep`

`boolean type` 대신 동작 종류(`CLICK`, `TYPE`, `SELECT`)와 `option`, 이름 열쇠(`key`, 없을 수 있음).

### 2. `PageRead`

`key(ref)`(종류, 이름, 같은 이름 가운데 몇 번째), `find(key)`, `identity` 와 `screen` 에 `toggle` 대상의 `checked` 를 넣는다. 화면 전체 목록에는 넣지 않는다.

### 3. `McpBrowserActPlan`, `McpBrowserTabTools`(정의의 `action` enum 에 `select`, `option` 칸), `McpBrowserTabCalls`

`select` 검사(`select`, 꺼지지 않음, 이름이 정확히 하나. 아니면 `invalid_step` 과 `options`), 한 줄 칸의 `\n` 거절.

### 4. `BrowserTabRequester.requestAct`, `BrowserPageActRunner.steps`

카드 줄 「끄기」·「켜기」·「고르기」, 여러 줄 글은 두 칸 들여 쓰기. 실행 칸 `{ref, action, text?, option?, key?}` 와 옛 모양(`type: true`).

### 5. `BrowserPageActs`

단계마다 같은 문서인지 보고 이름 열쇠로 다시 찾는다(이름이 하나뿐이던 대상은 그 이름이 하나면 한다. 여럿이던 대상은 지금처럼 목록이 같아야 한다). `select` 는 `op: select`, 편집기 `\n` 은 조각마다 `Input.insertText` 와 `op: paragraph`(`insertParagraph`, 편집기 글이 비었으면 `editor_cleared`), `textarea` 는 한 번에 넣는다.

### 6. `page-read.js`

`op: select`, `op: paragraph`.

### 7. 테스트

`McpBrowserActPlanTest` 에 `select` 받기·거절과 한 줄 칸 `\n` 거절, `BrowserPageActsTest` 에 이름 열쇠로 다시 찾기, 이름이 같은 요소가 여럿인 뒤 단계의 `STOPPED`, 켜짐 상태가 바뀐 스위치, `editor_cleared`, `BrowserPageActRunnerTest` 에 옛 실행 칸(`type: true`) 읽기, `BrowserTabRequesterTest` 에 카드 줄 문구, 브라우저 테스트에 Enter 로 보내는 가짜 편집기 사례를 더한다.

## 검증

```bash
cd backend && ./gradlew test --tests 'com.bifos.assistant.mcp.application.McpBrowserActPlanTest' --tests 'com.bifos.assistant.browser.application.BrowserPageActsTest' --tests 'com.bifos.assistant.connector.action.application.BrowserTabRequesterTest'
cd web && pnpm exec playwright test test/browser/page-read-script.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/browser/application/dto/PageStep.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/application/dto/PageRead.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/application/BrowserPageActs.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/application/PageReadScript.java` | 수정 |
| `backend/src/main/resources/browser/page-read.js` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpBrowserActPlan.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpBrowserTabTools.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/presentation/McpBrowserTabCalls.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/BrowserTabRequester.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/BrowserPageActRunner.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/application/McpBrowserActPlanTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/browser/application/BrowserPageActsTest.java` | 수정 |
| `web/test/browser/page-read-script.spec.ts` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/action/application/BrowserTabRequesterTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/action/application/BrowserPageActRunnerTest.java` | 수정 |
