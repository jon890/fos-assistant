# Phase 03. 합성 평가 도구와 주문서 판정 연결

**Execution profile**: standard

## 목표

평가 대화 표지를 확인하고 일반 도구를 격리 세션으로만 보낸다. 공용 파일 버전과 같은 세션의 검색, 선택, 주문서와 넘기기 순서, 제출 수를 대조한다.

**범위 외**: 승인 실행기의 교체와 화면 전환.

## 컨텍스트

**요구사항**: REQ1, REQ4, REQ9

**근거 문서**: `docs/features/connectors/shopping-order-by-model/spec.md`, `docs/features/connectors/shopping-order-by-model/design.md`

## 의도 메모

모델이 쓴 용도와 화면 글은 권한을 증명하지 않는다. 평가 사용자의 실제 결제 금지는 유지한다.

## 작업 항목

### 1. EvalRunner

평가 대화 표지를 확인하고 일반 도구를 격리 세션으로만 보낸다. 공용 파일 버전과 같은 세션의 검색, 선택, 주문서와 넘기기 순서, 제출 수를 대조한다.

### 2. SyntheticOrdersTest

`backend/core/src/test/java/com/bifos/assistant/quality/synthetic/application/SyntheticOrdersTest.java`, `browser-image/tests/synthetic-store.test.ts`에서 정상인 경우와 권한이나 관측 정보가 사라진 경우를 대조하고 거절 뒤 실행 건수를 확인한다.

## 검증

아래 대상 테스트가 모두 통과한다.

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests '*SyntheticOrdersTest'
node --test browser-image/tests/synthetic-store.test.ts
```

## 변경 파일

| 파일 | 변경 |
| --- | --- |
| `backend/app/src/test/java/com/bifos/assistant/connector/approval/application/ProductOffersTest.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/domain/BrowserEffects.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/domain/BrowserScreenLink.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/service/application/BrowserServiceGate.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/service/domain/ServiceOperation.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/conversation/domain/RunSession.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorPolicyService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/financial/application/PurchaseOrigins.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/CheckoutDrafts.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/CheckoutPreparationGrants.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/ProductOffers.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpCallerResolver.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/port/SyntheticBrowser.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/browser/application/BrowserPurchaseGrant.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/presentation/McpBrowserTabCalls.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/taskknowledge/application/McpTaskKnowledgeRead.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/application/EventToolGuard.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/quality/application/EvalRunner.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/quality/application/EvalRuns.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/quality/application/QuestionConversations.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/quality/synthetic/application/SyntheticOrders.java` | 수정 |
| `backend/core/src/main/resources/quality/bundles/shopping-order-by-model.json` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/chat/RunSessionTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/connector/approval/application/FinancialConnectorTestBase.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/application/McpCallerResolverTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/presentation/McpBrowserTabCallsTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/quality/synthetic/application/SyntheticOrdersTest.java` | 수정 |
| `browser-image/service/acts.ts` | 수정 |
| `browser-image/service/page-read.ts` | 수정 |
| `browser-image/service/protocol.ts` | 수정 |
| `browser-image/service/server.ts` | 수정 |
| `browser-image/service/synthetic-store.ts` | 수정 |
| `browser-image/tests/acting-image.mjs` | 수정 |
| `browser-image/tests/acts.test.ts` | 수정 |
| `browser-image/tests/fixtures/service/responses.json` | 수정 |
| `browser-image/tests/fixtures/service/signing.json` | 수정 |
| `browser-image/tests/synthetic-store.test.ts` | 수정 |
| `docs/features/admin/agent-quality/design.md` | 수정 |
| `docs/features/connectors/shopping-order-by-model/README.md` | 수정 |
