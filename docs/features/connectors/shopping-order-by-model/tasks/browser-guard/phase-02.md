# Phase 02. 두 화면 도구가 같은 문서와 요소의 효과를 대조

**Execution profile**: standard

## 목표

읽은 탭과 문서, 요소에 허용한 동작을 묶고 명령 직전 다시 대조한다. 권한이 없거나 바뀌면 일반 조작으로 주문서를 열지 않는다.

**범위 외**: 승인 실행기의 교체와 화면 전환.

## 컨텍스트

**요구사항**: REQ1, REQ4, REQ12

**근거 문서**: `docs/features/connectors/shopping-order-by-model/spec.md`, `docs/features/connectors/shopping-order-by-model/design.md`

## 의도 메모

모델이 쓴 용도와 화면 글은 권한을 증명하지 않는다. 평가 사용자의 실제 결제 금지는 유지한다.

## 작업 항목

### 1. BrowserPageActs

읽은 탭과 문서, 요소에 허용한 동작을 묶고 명령 직전 다시 대조한다. 권한이 없거나 바뀌면 일반 조작으로 주문서를 열지 않는다.

### 2. BrowserEffectsTest

`backend/core/src/test/java/com/bifos/assistant/browser/domain/BrowserEffectsTest.java`, `backend/core/src/test/java/com/bifos/assistant/mcp/browser/application/BrowserPurchaseGrantTest.java`, `browser-image/tests/acts.test.ts`에서 정상인 경우와 권한이나 관측 정보가 사라진 경우를 대조하고 거절 뒤 실행 건수를 확인한다.

## 검증

아래 대상 테스트가 모두 통과한다.

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests '*BrowserEffectsTest'
node --test browser-image/tests/acts.test.ts
```

## 변경 파일

| 파일 | 변경 |
| --- | --- |
| `backend/app/src/test/java/com/bifos/assistant/connector/approval/application/ProductOffersTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/connector/approval/application/SubtaskProductOffersTest.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserPageActs.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/PageReadScript.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/dto/PageRead.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/domain/BrowserEffects.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/domain/BrowserScreenLink.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/service/application/BrowserServiceScreens.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorActionService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorApprovalResume.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorFinancialApproval.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/financial/application/PurchaseOrigins.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/CheckoutPreparationGrants.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpBrowserTabTools.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/port/PurchasePreparationGrants.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/browser/application/BrowserPurchaseGrant.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/browser/application/McpBrowserClicks.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/application/BrowserPageActsTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/domain/BrowserEffectsTest.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/connector/approval/application/FinancialConnectorTestBase.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/browser/application/BrowserPurchaseGrantTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/presentation/McpBrowserTabCallsTest.java` | 수정 |
| `browser-image/service/acts.ts` | 수정 |
| `browser-image/service/page-read.ts` | 수정 |
| `browser-image/service/screen-service.ts` | 수정 |
| `browser-image/tests/acts.test.ts` | 수정 |
