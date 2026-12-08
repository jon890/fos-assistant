# Phase 05. 비서 일마다 탭 하나를 쓰고 일이 끝나면 그 일의 탭을 닫는다

**Execution profile**: standard

## 목표

비서 일이 차례를 쥔 동안 만든 탭을 그 일에 붙여 두고, `browser_tab_open` 은 그 일의 탭에서 주소를 바꾼다. 일이 끝나면 지킬 탭과 남긴 탭을 빼고 닫는다. 새 MCP 도구 `browser_tab_keep` 과 도구 안내 글을 더하고, 품질 묶음 `browser-lock` 을 만든다.

**범위 외**: 열어 둔 탭 카드와 닫힌 탭 표시(PR2).

## 컨텍스트

- 탭의 주인 열쇠는 탭이 생기는 순간 차례를 쥔 열쇠다(중계의 `/json/new` 와 Control Plane 도구의 탭 열기). 새 창은 주인이 바뀔 때 탭 목록과 연 탭(`CdpConnector.openers`)을 읽어 정한다.
- 지킬 탭은 `BrowserKeptTabs`(열린 넘기기, 살아 있는 `WAITING` 승인 줄, 탭을 가리키는 기다리는 승인 줄)와 로그인 탭(`BrowserLoginHold.guarded`)이다. 탭을 가리키는 기다리는 승인 줄(화면 조작 카드, 탭을 가리키는 플러그인 승인 카드)은 이 phase 에서 `ConnectorBrowserKeptTabs` 에 더한다(스펙 DECISION22).
- `BrowserWorkTabs.forget` 은 브라우저를 켜고 끌 때(`UserBrowserService`) 부른다.
- 사람 차지 동안은 어떤 탭도 닫지 않는다.

**요구사항**: REQ3, REQ4

**근거 문서**: `docs/features/browser/browser-lock/design.md` 의 "비서 일의 탭", "탭을 닫는 때", "Hermes 도구 안내(PR1)"

## 의도 메모

- 플러그인은 지금처럼 호출마다 자기 탭 하나를 쓰고, 남긴 탭은 일이 끝날 때 닫는다.
- `browser_tab_keep` 의 실행 기록에는 탭 번호와 사이트 이름만 남긴다(`WithheldToolContent`).
- 브라우저가 다시 켜지거나 꺼지면 그 브라우저의 기록을 지운다.

## 작업 항목

### 1. `browser/lock/application/BrowserWorkTabs.java`

탭의 주인 열쇠, 열쇠의 지금 탭, 닫을 탭, 남긴 탭, 본 탭을 브라우저마다 메모리에 둔다. `opened(browserId, tab)`, `used(browserId, key, tab)`, `current(browserId, key)`, `keep(browserId, key, tab)`, `ownerChanged(userId)`, `ended(userId, key)`, `sweep()`, `forget(browserId)`.

### 2. 차례 줄과 연결

`BrowserTurns` 가 열쇠를 `GONE` 으로 빼고 맡아 둔 자리에도 없을 때, 맡아 둔 자리가 수명을 다할 때 `BrowserWorkTabs.ended` 를 부른다. 맡아 둔 자리를 받는 열쇠는 그 탭을 함께 받는다.

### 3. 도구

- `browser_tab_open`: 그 일의 지금 탭이 그 일의 탭이고 지킬 탭이 아니면 그 탭에서 주소를 바꾸고 `reused: true`.
- `browser_tab_keep`(새 도구, `McpBrowserTabDefinitions`, `McpBrowserTabCalls`, `McpToolCatalog`).
- `browser_tabs`: 다른 열쇠의 탭과 닫을 탭을 뺀다.
- 도구 설명 글(`browser_tab_open`, 읽기와 조작 도구, `browser_tab_keep`, `browser_tab_close`, `browser_turn_wait`).

### 4. 품질 묶음

`backend/core/src/main/resources/quality/bundles/browser-lock.json`: "여러 사이트를 차례로 보기", "지도에서 강남역 열어 줘" 문항.

### 5. 테스트

- `BrowserWorkTabsTest`: 주소 바꾸기, 사람 탭, 지킬 탭, 새 창 옮기기와 되돌아오기, 사람 차지 동안 생긴 팝업, `ended` 의 지킬 탭과 넘겨받은 탭과 남긴 탭과 맡아 둔 자리, 사람 차지 동안 닫지 않음.
- `McpBrowserTabToolsTest`: `browser_tab_open` 의 재사용, `browser_tab_keep`.
- `EvalBundlesTest`(기존): 새 묶음 형식.
- 차례 줄과 함께 도는 통합 테스트: 일이 끝나면 그 일의 탭이 닫히고, 플러그인 탭도 일이 끝날 때 닫힌다(스펙 DECISION29).

## 검증

```bash
cd backend && ./gradlew :core:test --tests '*BrowserWorkTabsTest' --tests '*BrowserTurnsTest' --tests '*McpToolCatalogTest' --tests '*EvalBundlesTest'
cd backend && ./gradlew :app:test --tests '*McpBrowserTabToolsTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/browser/lock/application/BrowserWorkTabs.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/lock/application/BrowserTurns.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserGateway.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserTabControl.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpBrowserTabDefinitions.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpToolCatalog.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/presentation/McpBrowserTabCalls.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/runtime/domain/WithheldToolContent.java` | 수정 |
| `backend/core/src/main/resources/quality/bundles/browser-lock.json` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/action/application/ConnectorBrowserKeptTabs.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/lock/application/BrowserWorkTabsTest.java` | 신규 |
| `backend/app/src/test/java/com/bifos/assistant/mcp/McpBrowserTabToolsTest.java` | 수정 |
