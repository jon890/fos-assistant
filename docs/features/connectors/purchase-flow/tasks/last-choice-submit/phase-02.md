# Phase 02. 선택 대조와 전송 기록

**Execution profile**: deep

## 목표

선택 대조와 전송 기록을 구현하고 새 접수 전환 전의 동작을 유지한다.

**범위 외**: 플러그인 결제, 화면과 작업 지식, 신규 접수 전환, 운영 접근.

## 컨텍스트

**요구사항**: REQ4, REQ7, REQ8, REQ9, REQ11, REQ14, REQ16

**근거 문서**: `docs/features/connectors/purchase-flow/spec.md`, `docs/features/connectors/purchase-flow/design.md`, `docs/features/connectors/payment-handoff/design.md`, `docs/features/connectors/shopping-order-by-model/design.md`

## 의도 메모

- 제출 전 기록이 복구의 유일한 근거다. 실제 결제 없이 격리된 저장소와 브라우저로 확인한다.

## 작업 항목

### 1. 선택 대조와 전송 기록

browser_page_act에서 한 번의 클릭에만 제출 조건을 받는다. 마지막 선택과 상품, 판매처, 옵션, 수량, 포인트와 가린 카드, 배송지를 대조한다. 변경액을 저장하고 즉시 결제 인상이면 확인을 기다린다. 선택과 시도별 금액을 결제 묶음에 봉인해 커밋한 호출만 누른다. 도중에 끊기면 제출을 되풀이하지 않는다.

제출 계약은 `{"purchase":true,"steps":[{"action":"click","ref":"e1"}],"submission":{"offerId":"UUID","revision":3,"product":"머그컵","store":"판매처","options":["색 흰색"],"quantity":1,"pointsKrw":2000,"card":"카드 •••• 1234","destination":"집","orderTotalKrw":18900,"chargeKrw":16900,"humanConfirms":false}}`이다. 전액일 때 card와 배송지 없는 주문의 destination은 비운다. 누락한 humanConfirms는 false다. 브라우저 이미지 수정 범위와 이전 접수의 계약을 지키기 위해 agent-tools.ts와 공용 생성물은 유지하고 McpToolCatalog에서 신규 접수 전환 시에만 서버가 submission 정의를 더한다. `McpBrowserTabCallsTest`로 묶음 거절을 검증한다.

### 2. 회귀 검사

`McpToolCatalogTest`에서 전환 전에는 원래 계약만 유지하고 전환 뒤에만 제출 조건을 받는지 검증한다.

`ChoicePaymentTest`, `ChoiceSubmissionTest`에서 인수 검증 표의 해당 사례를 테스트한다. 거절된 요청은 클릭하지 않았는지 확인하고 기존 구매도 함께 돌린다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests "*McpToolCatalogTest" --tests "*ChoicePaymentTest" --tests "*McpBrowserTabCallsTest" :app:test --tests "*ChoiceSubmissionTest"
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/test/java/com/bifos/assistant/mcp/browser/application/BrowserPurchaseGrantTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/application/McpToolCatalogTest.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpToolCatalog.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/presentation/McpBrowserTabCallsTest.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/port/PurchaseSubmissions.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/presentation/McpBrowserTabCalls.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpBrowserTabTools.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/browser/application/BrowserPurchaseGrant.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/LastChoiceOffers.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/ChoiceCards.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/domain/PaymentFlow.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/domain/PaymentKind.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/domain/ChoicePayment.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/application/ChoiceSubmissions.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/connector/payment/domain/ChoicePaymentTest.java` | 신규 |
| `backend/app/src/test/java/com/bifos/assistant/connector/approval/application/ChoiceSubmissionTest.java` | 신규 |
