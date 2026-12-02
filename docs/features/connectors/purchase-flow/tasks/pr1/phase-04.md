# Phase 04. 구매 탭 허락으로 그 탭의 화면 조작을 카드 없이 돌린다

**Execution profile**: standard

## 목표

승인 줄이 비서를 기다리는 동안 그 탭의 `browser_page_act` 가 카드 없이 돌고, 허락이 지키는 조건만 코드가 본다.

**범위 외**: 결제 단추 누르기(PR4).

## 컨텍스트

**요구사항**: REQ7

**근거 문서**: `docs/features/connectors/purchase-flow/design.md` 의 "PR1 구매 탭 허락", "허락한 단계의 실행"

- `McpBrowserTabTools.act` 는 `McpBrowserActPlan.refusal` 을 지난 뒤 카드를 요청한다. 파일이 500줄 상한에 가까워 판정은 새 클래스 `McpPurchaseGrant` 에 둔다.
- 승인 줄은 `connector` 가 갖고 `mcp` 는 포트 `PurchaseTabGrants` 로 묻는다.
- `BrowserPageActs.act` 에 `allowHuman` 과 판정 때 주소를 더하고, `page-read.js` 는 `allow_human` 이 있을 때만 결제 단추를 누른다.

## 작업 항목

### 1. 포트 `mcp/application/port/PurchaseTabGrants`, 구현 `connector/approval/application/ConnectorPurchaseTabGrants`.
### 2. `McpPurchaseGrant` 판정과 `McpBrowserTabTools.act` 연결.
### 3. `BrowserPageActs.act` 의 `allowHuman`, 주소 재확인, `page-read.js` 의 `allow_human`.
### 4. 문서: `browser/agent-browser/README.md` 의 도구, `naver-shopping/README.md` 의 주문서 준비와 채우기, `browser/browser-cowork/design.md` 의 PR4 이어 가기, `backend/docs/data-schema.md`, `hermes/plugins/dashboard-profile-api/README.md`.
### 5. 테스트: `McpPurchaseGrantTest`, `McpBrowserTabToolsTest`, `BrowserPageActsTest`.

## 검증

```bash
cd backend && ./gradlew test --tests '*McpPurchaseGrant*' --tests '*McpBrowserTabToolsTest' --tests '*BrowserPageActsTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpPurchaseGrant.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/port/PurchaseTabGrants.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorPurchaseTabGrants.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/application/BrowserPageActs.java` | 수정 |
| `backend/src/main/resources/browser/page-read.js` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/application/McpPurchaseGrantTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/browser/application/BrowserPageActsTest.java` | 수정 |
