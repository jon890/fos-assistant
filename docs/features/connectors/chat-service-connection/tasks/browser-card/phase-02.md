# Phase 02. 실행이 다룬 마지막 탭과 그림 API

**Execution profile**: standard

## 목표

루트 실행마다 마지막으로 다룬 탭을 JVM 메모리(`BrowserRunTabs`)에 두고, 주인만 그 탭의 작은 그림을 받는 API 를 연다.

**범위 외**: `service_connect` 의 기록(PR2). 웹 카드(phase 03).

## 컨텍스트

**요구사항**: REQ9

**근거 문서**: `docs/features/connectors/chat-service-connection/design.md` 의 「PR5 브라우저 카드」, 설계 DECISION3, DECISION4

- 층 순서는 `browser` < `usage` < `chat` < `mcp` < `connector` 다(`TopLevelPackageOrder`).
- 브라우저 도구는 `mcp/application/McpBrowserTabTools.java` 이고 `caller.originExecution().treeRootId()` 가 루트다.
- 플러그인 중계의 탭 쥐기는 `browser/application/BrowserGateway.holdTab` 이다. 포트 모양은 `browser/application/port/BrowserGrantOwners.java` 를 따른다.
- turn 닫힘은 `chat/turn/application/TurnCancellation.close` 의 `TurnClosed` 다.
- 열린 승인은 `ConnectorActionRepository.findPublicIdsForTree` 가 트리로 찾는다.

## 의도 메모

- 기록은 메모리뿐이다. 다시 뜨면 사라지고 카드는 그림 없이 끝난 모습이다.
- 그림은 저장하지 않고 로그에 남기지 않는다. 꺼진 브라우저는 켜지 않고 204 다.

## 작업 항목

### 1. `browser/application/BrowserRunTabs.java`

`record(root, browserId, tabId, site)`, `find(root)`, `runEnded(root)`, `cardClosed(root)`. 실행이 끝났고 열린 사람 카드가 없으면 지운다. 끝난 루트는 최근 1000개를 기억해, turn 이 닫힌 뒤 도는 맡긴 실행이 다시 적지 못하게 한다(닫히는 쪽). 열린 카드는 포트 `BrowserRunCards.waiting(root)`(connector 구현)로 본다.

### 2. 플러그인 탭의 루트

포트 `BrowserRunOrigins.root(userId)`(connector 구현). 「내 브라우저」 를 쓰는 플러그인 도구가 마지막 도구인 도는 실행의 루트가 정확히 하나일 때만 돌려준다. `BrowserGateway.holdTab` 이 적는다.

### 3. 기록과 지우기

`McpBrowserTabTools` 의 읽기, 사진, 열기, 닫기, 조작이 적는다. `TurnClosed` 에 실행 번호를 더하고, 새 chat 부품 `BrowserRunEnds` 가 닫기 리스너로 `runEnded` 를 부른다(`TurnCancellation` 은 파일 길이 상한 가까이라 한 줄만 고친다). connector 의 넘기기 닫기와 승인 결정·만료가 `cardClosed` 를 부른다.

### 4. 카드 응답의 루트 실행

넘기기 응답(`HandoffView.originExecutionId`)은 모든 단계에서 그 실행 트리의 루트 번호를 준다. 승인 응답에 `rootExecutionId` 를 더한다. 웹이 답의 실행 번호와 맞춘다.

### 5. 그림 API

`GET /api/v1/chat/conversations/{c}/executions/{e}/browser-card` 는 `{tabId, site, live}`, `.../browser-frame` 은 JPEG(폭 480, 품질 60), `Cache-Control: no-store`. 주인 확인과 그 실행이 그 대화의 것인지 본다.

### 6. 테스트

`BrowserRunTabsTest`(새로), `BrowserFrameControllerTest`(새로).

## 검증

```bash
cd backend && ./gradlew test --tests '*BrowserRunTabsTest' --tests '*BrowserFrameControllerTest' --tests '*McpBrowserTabToolsTest' --tests '*ChatStopTest' --tests '*ArchitectureTest'
cd backend && ./gradlew checkstyleMain checkstyleTest spotlessCheck
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/browser/application/BrowserRunTabs.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/application/BrowserRunFrames.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/application/port/BrowserRunCards.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/application/port/BrowserRunOrigins.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/ConnectorBrowserRuns.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/presentation/BrowserFrameController.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpBrowserTabTools.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/TurnCancellation.java` | 수정 (한 줄) |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/BrowserRunEnds.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/mcp/McpBrowserTabToolsTest.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/application/BrowserGateway.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/ConnectorHandoffs.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/dto/HandoffView.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/browser/application/BrowserRunTabsTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/chat/turn/presentation/BrowserFrameControllerTest.java` | 신규 |
