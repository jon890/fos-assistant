# Phase 02. 띠의 다 했어요 API 와 기다림, 탭, 승인 줄의 칸(서버)

**Execution profile**: standard

## 목표

설계 "PR2 화면과 API" 표의 나머지 API 를 더한다. `POST /api/v1/handoffs/{handoffId}/finish`, `browser_turn_wait` 줄의 `detailKind`, `browser_tab_keep` 줄의 탭 번호, 하위 작업 줄의 `progress.browserWait`, 승인 줄 목록의 `browserQueue`.

**범위 외**: 웹.

## 컨텍스트

**요구사항**: REQ2, REQ4, REQ8, REQ9, REQ11

**근거 문서**: `docs/features/browser/browser-lock/design.md` 의 "PR2 화면과 API", "돌려주기와 이어 가기"

- 돌려주기의 카드 처리는 `connector/browserlock/application/BrowserGiveBackResumer.resume` 이다. finish 는 같은 처리를 카드 하나에 돌리고 `human_held_at` 을 건드리지 않는다.
- 도구 줄의 사이트는 `runtime/application/BrowserToolSites` 가 호출 번호로 적고 `ChatRunEvents` 가 끝 사건의 `detail` 로 붙인다. 저장된 답은 `chat/turn/application/dto/ActivityUse` 가 `execution_event.detail` 에서 읽는다.
- 하위 작업 브라우저 대기 글은 `WorkTaskCards.withBrowserWaits` 가 만든다.
- 승인 단추 응답의 `browserQueue` 는 `ConnectorApprovalBrowser.queue` 가 준다.

## 의도 메모

- `browser_tab_keep` 의 탭 번호는 새 컬럼 없이 그 줄의 `detail` 에 `<탭 번호> <사이트>` 모양으로 적고 한 곳(`runtime.domain` 의 작은 형식 클래스)이 쓰고 읽는다. 브라우저 도구의 `detail` 은 서버만 적는다.
- `detailKind` 는 진행 중인 답(스트림 사건)에만 둔다. 기다림 글과 돌려주기 단추는 답이 도는 동안에만 뜻이 있다.
- finish 의 응답은 카드 닫기 API 와 같은 `HandoffCloseView` 다.

## 작업 항목

### 1. 계약: `chat.yaml` 에 finish 경로, `ChatStreamEvent.detailKind`, `tabId`, 작업 과정 용례의 `tabId`, `TaskCardProgress.browserWait`. `common.yaml` 의 `BrowserQueueView` 설명에서 "승인 단추의 응답에만" 을 고친다.
### 2. `BrowserGiveBackResumer.finish(CurrentUser, UUID)` 와 컨트롤러.
### 3. `BrowserToolSites` 에 사유 종류와 탭 번호를 적고 `RunEvent` 나 스트림 사건으로 보낸다.
### 4. `TaskCardProgress.browserWait`.
### 5. 승인 줄 목록 응답에 `browserQueue`.

대화의 승인 카드 목록이 `ConnectorActionView` 를 만드는 곳에서 `ConnectorApprovalBrowser.queue` 를 붙인다.
### 6. 테스트: finish 통합 테스트 셋(설계 검증 전략 REQ2 줄), `McpBrowserTurnWaitToolTest` 의 사유 종류, 탭 번호 형식, 카드 응답의 `browserWait`, 목록의 `browserQueue`.

## 검증

```bash
cd backend && ./gradlew :app:test --tests '*BrowserGiveBack*' --tests '*ConnectorHandoffEndpoint*' --tests '*DelegatedTaskCards*' --tests '*McpBrowserTurnWait*' --tests '*BrowserToolSites*' --tests '*WorkTaskCards*' --tests '*ContractPaths*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `contracts/control-plane/chat.yaml` | 수정 |
| `contracts/control-plane/common.yaml` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/browserlock/application/BrowserGiveBackResumer.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/presentation/ConnectorHandoffController.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/runtime/application/BrowserToolSites.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/browser/application/McpBrowserTurnWaitTool.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/browser/application/McpBrowserWorkTabs.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/WorkTaskCards.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/dto/TaskCardProgress.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/connector/handoff/ConnectorHandoffEndpointTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/McpBrowserTurnWaitToolTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/connector/handoff/DelegatedTaskCardsTest.java` | 수정 |
