# Phase 01. 지금 화면과 도구 다섯

**Execution profile**: standard

## 목표

열린 창의 순서를 브라우저별로 기억한다. 주소 이동 전후의 차단 판정과 기존 읽기 보호를 유지하고 모델에는 탭 번호를 주지 않는다.

**범위 외**: 원격 화면 UI와 플러그인의 서비스 이전은 다음 PR에서 맡는다.

## 컨텍스트

**요구사항**: REQ1, REQ2, REQ3, REQ9

**근거 문서**: `docs/features/browser/browser-single-screen/design.md`

## 작업 항목

### 1. 현재 화면 동작 변경

열린 창의 순서를 브라우저별로 기억한다. 주소 이동 전후의 차단 판정과 기존 읽기 보호를 유지하고 모델에는 탭 번호를 주지 않는다. 설계 검증 표의 해당 사례를 테스트에 먼저 작성한다.

### 2. `backend/app/src/test/java/com/bifos/assistant/mcp/McpBrowserTabToolsTest.java` 검증

열린 순서와 팝업 닫기 뒤 지금 화면만 판정한다. 상한과 일 끝 닫기는 phase 03에서 검증한다. 도구 설명은 McpBrowserTabDefinitions가 소유하고 로그인 중 창 제외는 phase 04까지 유지한다.

## 검증

```bash
cd backend
orch slot heavy -- ./gradlew :app:test --tests "*McpBrowserTabToolsTest" --tests "*McpMemoryToolTest" --tests "*McpBrowserPurposeStepsTest"
orch slot heavy -- ./gradlew :core:test --tests "*BrowserCurrentScreenTest" --tests "*McpBrowserPageReadTest" --tests "*McpBrowserLoginNeededToolTest" --tests "*BrowserTabControlTest" --tests "*McpToolCatalogTest"
```

## 변경 파일

| 파일 | 변경 |
| --- | --- |
| `backend/app/src/test/java/com/bifos/assistant/mcp/McpBrowserTabToolsTest.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserAgentControl.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserTabControl.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpBrowserActPlan.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpBrowserTabDefinitions.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpBrowserTabTools.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/browser/application/McpBrowserLoginNeededTool.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/domain/BrowserScreenTools.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/presentation/McpBrowserTabCalls.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/application/McpToolCatalogTest.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserCurrentScreen.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/browser/application/BrowserCurrentScreenTest.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpToolCatalog.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/mcp/McpMemoryToolTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/mcp/McpBrowserPurposeStepsTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/application/McpBrowserPageReadTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/browser/application/McpBrowserLoginNeededToolTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/application/BrowserTabControlTest.java` | 수정 |
