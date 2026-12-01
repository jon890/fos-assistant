# Phase 02. 화면 조작 실행의 고르기·문단 나눔·이름으로 다시 찾기와 카드 없는 누르기

**Execution profile**: deep

## 목표

`BrowserPageActs` 가 고르기와 문단 나눔을 하고 대상을 이름 열쇠로 다시 찾으며, 카드 없는 누르기 하나를 한다. `BrowserTabControl.open` 은 꺼진 브라우저를 켤지 인자로 받는다.

**범위 외**: MCP 도구와 카드(phase 03), 오류 코드(phase 04).

## 컨텍스트

**요구사항**: REQ16, REQ17, REQ21, REQ25, REQ27

**근거 문서**: `docs/features/profile-browser-sync/design.md` 의 「두 번째 PR 쓰기 판정과 승인 없는 동작」, 「두 번째 PR 한 카드 안에서 화면 구성이 바뀔 때」, 「두 번째 PR 문단 나눔과 고르기」, 「두 번째 PR 의 실패와 일관성」

- 실행 흐름은 `BrowserPageActs.run` 이다. 승인 지문을 확인한 화면을 `approvedRead` 로 두고 단계마다 다시 읽는다.
- 테스트 `BrowserPageActsTest` 는 가짜 CDP(`FakeCdp`)로 식의 답을 꾸민다.

## 의도 메모

- `PageStep` 은 `boolean type` 대신 `Action`(`CLICK`, `TYPE`, `SELECT`)과 `option` 을 갖는다.
- 카드 없는 링크 누르기는 요소의 `click()` 을 부르지 않고 `Page.navigate` 로 옮긴다. 페이지의 클릭 처리가 돌지 않는다.
- 문단 나눔에서 편집기 글이 비면 `PageActStatus.EDITOR_CLEARED` 로 끝내고 한 단계 수를 함께 낸다.
- 첫 단계 전에 승인 지문을 확인하는 순서를 바꾸지 않는다. 이름 열쇠를 그 화면에서 얻으므로 이 순서가 이름 열쇠의 출처를 보장한다.
- 이 phase 만으로 컴파일되게, `PageStep` 을 부르는 `McpBrowserActPlan`, `BrowserTabRequester`, `BrowserPageActRunner`(새 상태의 분기 포함), `McpBrowserTabCalls` 를 함께 고친다. 옛 `open(userId, url)` 은 phase 03 이 실행기를 지울 때까지 남긴다.

## 작업 항목

### 1. `PageStep`, `PageActStatus`, 새 `PageClickResult`, `PageClickStatus`

- `PageStep(ref, action, text, option)` 과 `click`, `type`, `select` 생성 함수.
- `PageActStatus.EDITOR_CLEARED`.
- 카드 없는 누르기 결과: `OK`, `NEEDS_APPROVAL`, `HUMAN_ONLY`, `UNKNOWN_ELEMENT`, `PAGE_CHANGED`, `BROWSER_STOPPED`, `UNKNOWN_TAB`, `BLOCKED_SITE` 와 사이트 이름.

### 2. `BrowserPageActs`

- `run`: 단계마다 같은 문서인지 본 뒤 `now.locate(approvedRead, step.ref())` 로 지금 번호를 찾고, 그 번호로 식을 부른다.
- `perform`: `SELECT` 는 `op: select`. `TYPE` 은 초점을 옮긴 뒤 편집기이고 글에 `\n` 이 있으면 조각마다 `Input.insertText`, 조각 사이에 `op: paragraph`(앞 조각을 함께 보낸다)를 부른다. 나머지 칸은 글 전체를 한 번에 넣는다.
- `click(userId, tabId, ref)`: 사람 잠금(`BROWSER_HUMAN_HELD`), 꺼짐, 목록, 막는 사이트를 `act` 와 같은 순서로 보고 붙어서 읽는다. 요소가 없으면 `UNKNOWN_ELEMENT`, 사람 몫이면 `HUMAN_ONLY`, `free_click` 이 아니면 `NEEDS_APPROVAL` 이다. 그 뒤에만 탭을 쥐고, 링크면 `links` 의 주소를 다시 `readable` 로 본 뒤 `Page.navigate`, 아니면 `free: true` 명령으로 누른다. 식이 `ok: false` 면 `PAGE_CHANGED`.

### 3. `BrowserTabControl.open(userId, url, start)`

- `start` 가 거짓이고 브라우저가 꺼져 있으면 열지 않고 빈 값을 돌려준다. 돌려주는 값은 `Optional<String>` 이다.

### 4. 테스트 `BrowserPageActsTest`

- 체크 칸을 누른 뒤 요소 수가 바뀌어도 이름이 하나뿐인 「저장」 단계는 하고, 이름이 같은 요소가 여럿인 뒤 단계는 `STOPPED` 다.
- 승인 뒤 스위치의 켜짐 상태가 바뀌면 `SCREEN_CHANGED` 다.
- 고르기 단계가 `op: select` 를 부른다. 편집기의 `\n` 글은 조각과 문단 나눔 차례로 가고, 문단 나눔이 `ok: false` 면 `EDITOR_CLEARED` 다.
- 카드 없는 누르기: 링크는 `Page.navigate` 만 하고 요소를 누르는 식을 부르지 않는다. 펼치기 단추는 `free: true` 명령이다. `free_click` 이 아닌 요소와 사람 몫 요소는 누르지 않는다.
- `BrowserTabControlTest`: `start` 가 거짓이고 꺼져 있으면 열지 않고 빈 값이다.

## 검증

```bash
cd backend && ./gradlew test --tests '*BrowserPageActsTest' --tests '*BrowserTabControlTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/browser/application/dto/PageStep.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/application/dto/PageActStatus.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/application/dto/PageClickResult.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/application/BrowserPageActs.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/application/BrowserTabControl.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/browser/application/BrowserPageActsTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/browser/application/BrowserTabControlTest.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/application/dto/PageClickStatus.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpBrowserActPlan.java` | 수정 (호출부) |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/BrowserTabRequester.java` | 수정 (호출부) |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/BrowserPageActRunner.java` | 수정 (호출부와 새 상태) |
| `backend/src/main/java/com/bifos/assistant/mcp/presentation/McpBrowserTabCalls.java` | 수정 (호출부) |
