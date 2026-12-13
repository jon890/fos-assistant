# Phase 01. 사람이 시작한 대화에서만 구매 준비와 실행 허용

**Execution profile**: standard

## 목표

사람이 보낸 질문과 실행의 부모, 현재 하위 작업, 시작 요청, 사용자와 에이전트를 조회한다. 상품 선택, 준비, 승인, 실행 직전에 다시 검사한다.

**범위 외**: 승인 실행기의 교체와 화면 전환.

## 컨텍스트

**요구사항**: REQ4, REQ12

**근거 문서**: `docs/features/connectors/shopping-order-by-model/spec.md`, `docs/features/connectors/shopping-order-by-model/design.md`

## 의도 메모

모델이 쓴 용도와 화면 글은 권한을 증명하지 않는다. 평가 사용자의 실제 결제 금지는 유지한다.

## 작업 항목

### 1. PurchaseOrigins

사람이 보낸 질문과 실행의 부모, 현재 하위 작업, 시작 요청, 사용자와 에이전트를 조회한다. 상품 선택, 준비, 승인, 실행 직전에 다시 검사한다.

### 2. PurchaseOriginsTest

`backend/core/src/test/java/com/bifos/assistant/connector/financial/application/PurchaseOriginsTest.java`, `backend/app/src/test/java/com/bifos/assistant/connector/approval/application/ProductOffersTest.java`, `backend/app/src/test/java/com/bifos/assistant/connector/approval/application/CheckoutApprovalTest.java`, `backend/app/src/test/java/com/bifos/assistant/connector/approval/application/SubtaskProductOffersTest.java`에서 정상인 경우와 권한이나 관측 정보가 사라진 경우를 대조하고 거절 뒤 실행 건수를 확인한다.

## 검증

아래 대상 테스트가 모두 통과한다.

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests '*PurchaseOriginsTest' :app:test --tests '*ProductOffersTest' --tests '*CheckoutApprovalTest'
```

## 변경 파일

| 파일 | 변경 |
| --- | --- |
| `backend/app/src/test/java/com/bifos/assistant/connector/approval/application/CheckoutApprovalTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/connector/approval/application/ProductOffersTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/connector/approval/application/SubtaskProductOffersTest.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorActionService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorFinancialApproval.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorFinancialProducer.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/financial/application/ConnectorExecutionCurrent.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/financial/application/PurchaseOrigins.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/CheckoutDrafts.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/ProductOfferIntakeService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/ProductOffers.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/connector/approval/application/FinancialConnectorTestBase.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/connector/financial/application/PurchaseOriginsTest.java` | 신규 |
