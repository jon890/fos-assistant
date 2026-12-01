# Phase 03. MCP 도구: 카드 없는 누르기와 탭 열기·닫기, 고르기 단계와 카드 줄

**Execution profile**: deep

## 목표

새 도구 `browser_page_click` 을 두고, `browser_tab_open`, `browser_tab_close` 를 카드 없이 바로 한다. `browser_page_act` 가 `select` 단계를 받고 줄바꿈 든 글을 칸 종류마다 검사하며, 카드 줄이 켜짐 상태와 고르기를 보인다. 탭 열기·닫기 카드 실행기와 요청을 지운다.

**범위 외**: 승인 결과의 오류 코드와 이어 가기(phase 04).

## 컨텍스트

**요구사항**: REQ17, REQ21, REQ25, REQ27

**근거 문서**: `docs/features/profile-browser-sync/design.md` 의 「두 번째 PR 쓰기 판정과 승인 없는 동작」, 「두 번째 PR 문단 나눔과 고르기」, 「두 번째 PR 체크 칸, 스위치, 고르기 칸 읽기」

- 도구는 `McpBrowserTabTools`, 인자 모양은 `McpBrowserTabCalls`, 도구 이름 표는 `McpController` 의 호출 표와 `McpBrowserTabCalls.NAMES`(먼저 살펴보기에서도 받는 도구)다.
- 카드 요청은 `BrowserTabRequester`(포트 `BrowserTabRequests`), 단계 검사는 `McpBrowserActPlan` 이다.
- 실행 기록에 인자와 결과를 남기지 않는 도구 목록은 `WithheldToolContent.BROWSER_TOOLS` 다.

## 의도 메모

- 먼저 살펴보기 트리인지는 `ProactiveCheckGuard.isCheckTree` 로 본다(설계는 `checkOf` 를 적었고 같은 줄을 본다). 그 트리에서는 꺼진 브라우저를 켜지 않고 `browser_stopped` 다.
- 닫기는 같은 호출 안에서 읽은 목록의 주소 지문으로 `BrowserTabControl.close` 를 부른다. 번호 하나라도 목록에 없으면 아무것도 닫지 않는다.
- `ControlPlaneActions` 의 탭 열기·닫기 정책과 제목은 지난 줄을 카드로 그리도록 남긴다(설계 DECISION11).
- 막는 사이트 판정은 지금 자리(`BrowserSiteBlocks`, 링크의 `blocked`)만 쓴다.

## 작업 항목

### 1. `McpBrowserTabTools`, `McpBrowserTabCalls`, `McpController`

- `click(caller, tabId, ref)`: 스위치를 보고 `BrowserPageActs.click` 을 부른다. 거절은 `needs_approval`(`browser_page_act` 로 부르라는 안내), `human_only`, `unknown_element`, `page_changed` 와 읽기의 실패 상태다. 사이트 이름을 `BrowserToolSites` 에 적는다.
- `open`: 대화 검사를 지우고 바로 연다. 결과 `{status: ok, tab_id, site}`. 켜지 못하면 `unavailable`, 사람 잠금이면 `human_held`.
- `close`: 대화 검사를 지우고 바로 닫는다. 결과 `{status: ok, closed, skipped}`.
- `act`: `select` 단계(`option` 1~80자)를 받는다. 스키마를 바꾼다.
- 도구 설명: 열기·닫기는 「승인하면 열린다」 를 지우고 바로 한다고 쓴다. 읽기 설명과 `PAGE_NOTICE` 는 `free_click` 요소는 `browser_page_click` 으로 누르고 `checked`, `selected`, `options` 를 읽는다고 쓴다. 새 도구는 `free_click` 요소 하나만 카드 없이 누르고 그 밖은 `browser_page_act` 로 부른다고 쓴다. `McpBrowserTabToolsTest` 가 설명의 이 문장들을 본다.
- `NAMES` 와 호출 표에 새 도구를 더한다. `McpController` 는 이미 500줄이라 호출 표의 같은 줄에 붙인다.

### 2. `McpBrowserActPlan`, `BrowserActRequest`, `BrowserTabRequester`, `BrowserTabRequests`

- 한 줄 입력 칸에 `\n` 이 든 `type`, `select` 가 아닌 요소의 `select`, 꺼진 고르기 칸, 이름이 하나가 아닌 선택지는 `invalid_step` 이다. 선택지가 없으면 그 칸의 `options` 를 함께 돌려준다.
- 카드 줄: 켜고 끄는 대상의 누르기는 「끄기」, 「켜기」(라디오 단추는 눌러도 꺼지지 않으므로 「「이름」 고르기」), 고르기는 「「이름」 에서 「선택지」 고르기」, 여러 줄 글은 「「이름」 에 넣기」 아래 두 칸 들여 쓴 글이다. 실행 칸 `plan` 의 단계는 `{ref, action, text?, option?}` 이다.
- `requestClose`, `requestOpen`, `NOT_DISPLAYABLE` 을 지운다.

### 3. 지우는 실행기와 남는 도우미

- `BrowserTabOpenRunner`, `BrowserTabCloseRunner` 와 그 테스트를 지우고 `BrowserTabRunners.refs` 를 지운다.
- `BrowserPageActRunner.steps` 가 새 모양과 옛 모양(`type: true`)을 함께 읽는다.

### 4. 도구 목록과 웹

- `WithheldToolContent.BROWSER_TOOLS` 에 `browser_page_click`.
- `web/src/lib/tool-kind.ts`, `web/src/lib/tool-label.ts`: 새 도구의 종류와 이름표, 열기·닫기 이름표를 「열었어요」, 「닫았어요」 로 바꾼다.

### 5. 테스트

- `McpBrowserTabToolsTest`: 카드 없는 누르기와 거절(`needs_approval`, 사람 몫, 양식 제출), 열기와 닫기가 카드 없이 실행되고 막는 사이트와 목록에 없는 탭이 그대로 막히는지, 먼저 살펴보기와 예약 작업 실행에서도 누르기·열기·닫기가 거절되지 않고 같은 실행의 글자 넣기는 카드를 받는지, 살펴보기 트리에서 꺼진 브라우저를 켜지 않는지, 도구 줄에 사이트 이름만 남는지.
- `McpBrowserActPlanTest`, `BrowserTabRequesterTest`: `select` 와 `\n` 검사, 카드 줄의 「끄기」, 「고르기」, 들여 쓴 글.
- `BrowserPageActRunnerTest`: 옛 `plan` 모양을 읽는다.
- `web/test/unit/tool-label.test.ts`: 새 이름표.

## 검증

```bash
cd backend && ./gradlew test --tests '*McpBrowserTabToolsTest' --tests '*McpBrowserActPlanTest' --tests '*BrowserTabRequesterTest' --tests '*BrowserPageActRunnerTest' --tests '*BrowserTabRunnerTest' --tests '*McpMemoryToolTest' --tests '*HermesRunEventStreamTest'
cd web && node --test test/unit/tool-label.test.ts test/unit/tool-kind.test.ts
node --test test/repo/tool-label-coverage.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpBrowserTabTools.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/presentation/McpBrowserTabCalls.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/presentation/McpController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpBrowserActPlan.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/dto/BrowserActRequest.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/port/BrowserTabRequests.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/BrowserTabRequester.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/BrowserTabRunners.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/BrowserTabOpenRunner.java` | 삭제 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/BrowserTabCloseRunner.java` | 삭제 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/BrowserPageActRunner.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/runtime/domain/WithheldToolContent.java` | 수정 |
| `web/src/lib/tool-kind.ts` | 수정 |
| `web/src/lib/tool-label.ts` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/McpBrowserTabToolsTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/application/McpBrowserActPlanTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/action/application/BrowserTabRequesterTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/action/application/BrowserTabRunnerTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/action/application/BrowserPageActRunnerTest.java` | 수정 |
| `web/test/unit/tool-label.test.ts` | 수정 |
| `web/test/unit/tool-kind.test.ts` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/application/McpToolCatalogTest.java` | 수정 (생성자) |
| `backend/src/test/java/com/bifos/assistant/browser/application/PageReadSurrogateTest.java` | 수정 (생성자) |
| `backend/src/test/java/com/bifos/assistant/mcp/application/McpBrowserPageReadTest.java` | 수정 (생성자) |
| `backend/src/test/java/com/bifos/assistant/mcp/McpMemoryToolTest.java` | 수정 (도구 목록) |
| `backend/src/test/java/com/bifos/assistant/hermes/infra/HermesRunEventStreamTest.java` | 수정 (기록 숨김) |
