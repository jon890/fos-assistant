# Phase 03. 인증과 두 내역 대조 복구

**Execution profile**: deep

## 목표

인증과 두 내역 대조 복구를 구현하고 새 접수 전환 전의 동작을 유지한다.

**범위 외**: 플러그인 결제, 화면과 작업 지식, 신규 접수 전환, 운영 접근.

## 컨텍스트

**요구사항**: REQ4, REQ6, REQ9, REQ12, REQ15, REQ17

**근거 문서**: `docs/features/connectors/purchase-flow/spec.md`, `docs/features/connectors/purchase-flow/design.md`, `docs/features/connectors/payment-handoff/design.md`, `docs/features/connectors/shopping-order-by-model/design.md`

## 의도 메모

- 제출 전 기록이 복구의 유일한 근거다. 실제 결제 없이 격리된 저장소와 브라우저로 확인한다.

## 작업 항목

### 1. 인증과 두 내역 대조 복구

제출 기록에서만 인증 탭을 열고 내역 요청을 발급한다. 첫 제출 이후 이번 주문 한 건만 완료한다. 열 때 만료된 인증 화면은 결제와 주문 두 내역이 모두 비었을 때만 기한 안에 한 번 더 제출한다. 마침, 할 일, 재기동과 늦은 보고에서 재시도와 알림이 중복되지 않도록 한다.

내역 보고는 lookupId, readable, orders에 ordersReadable, paymentsReadable을 추가한다. 기존 보고는 readable만 따른다. 새 방식은 출처별 두 표시가 모두 필수이고 readable은 두 값의 논리곱과 일치해야 한다. 빠지거나 모순되면 재시도하지 않는다. 주문을 확인하려면 빈 값이 아닌 orderKey, 옵션이 없을 때도 빈 배열인 options, amountKind가 모두 있어야 한다. 빠지면 모호한 상태다. 각 줄은 기존 필드에 orderKey, options, amountKind(ORDER_TOTAL 또는 CHARGE)를 더한다. `McpPaymentCallsTest`, `McpPaymentToolsTest`에서 도구 정의와 입력을 대조한다. `PaymentFlowsTest`는 기존 경로 회귀를 검증하고 새 서버 검사는 ChoiceSubmissionTest로 분리한다.

### 2. 회귀 검사

`ChoicePaymentTest`, `ChoiceSubmissionTest`에서 인수 검증 표의 해당 사례를 테스트한다. 거절된 요청은 클릭하지 않았는지 확인하고 기존 구매도 함께 돌린다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests "*ChoicePaymentTest" --tests "*McpPaymentCallsTest" --tests "*McpPaymentToolsTest" :app:test --tests "*ChoiceSubmissionTest" --tests "*PaymentFlowsTest"
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/test/java/com/bifos/assistant/mcp/presentation/McpPaymentCallsTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/payment/application/McpPaymentToolsTest.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/application/PaymentFlows.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/application/PaymentHandoffService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/application/PaymentContinuations.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/application/PaymentTodos.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/application/PaymentWaitLimits.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/domain/PaymentOrderReport.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/domain/PaymentOrderMatch.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/payment/application/McpPaymentTools.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/payment/application/port/PaymentHandoffs.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/presentation/McpPaymentCalls.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/connector/payment/domain/ChoicePaymentTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/connector/approval/application/ChoiceSubmissionTest.java` | 수정 |
| `docs/features/connectors/purchase-flow/design.md` | 수정 |
| `docs/features/connectors/shopping-order-by-model/design.md` | 수정 |
| `docs/features/connectors/payment-handoff/design.md` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/ChoiceCards.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/LastChoiceOffers.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/SubtaskOfferWaits.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/domain/LastChoice.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/application/ChoiceSubmissions.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/application/PaymentHandoffGuards.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/application/PaymentHandoffReminders.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/application/PaymentStartupSweep.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/domain/PaymentFlow.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/infra/PaymentFlowCodec.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpBrowserTabTools.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpToolCatalog.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/domain/BrowserToolText.java` | 수정 |
| `backend/core/src/main/resources/mcp/browser-tools.json` | 수정 |
