# Phase 03. 승인 카드의 facts 와 choices, 배송지

**Execution profile**: standard

## 목표

구매 승인 카드 응답에 사이트와 무관한 두 묶음 `facts`(읽기 전용 줄)와 `choices`(고를 묶음)를 더하고, 플러그인이 읽은 배송지 한 줄을 `facts` 의 `shipping` 으로 보인다.

**범위 외**: 웹 그리기(PR7b). 승인 요청 본문(`pointsMode`, `cardId`)은 바꾸지 않는다. 옛 칸 `pointChoices`, `cards` 는 PR7b 가 옮길 때까지 남긴다.

## 컨텍스트

**요구사항**: REQ11

**근거 문서**: `docs/features/connectors/purchase-flow/design.md` 의 "승인 카드의 칸 계약"

- 승인 카드 응답은 `CheckoutDraft.view` 가 `PurchaseApprovalView` 로 만든다. 플러그인의 주문서 읽기 결과는 `CheckoutDrafts.readSheet` 가 읽는다.
- 쇼핑 플러그인의 주문서 읽기는 `connectors/naver-shopping/src/purchase-payment.ts` 의 `Sheet` 다.

## 작업 항목

### 1. 계약

`contracts/control-plane/common.yaml` 의 `PurchaseApprovalView` 에 `facts`, `choices` 와 그 항목 스키마를 더한다.

### 2. 코드

- `PurchaseApprovalView` 에 `facts`(종류 `shipping`, `delivery`, `subscription`, `note` 와 글)와 `choices`(종류 `points`, `payment_method` 와 선택지: 식별자, 표시 이름, `points` 는 사용액과 청구액과 고를 수 있는지)와 각 묶음의 기본 선택을 더한다. 포인트 선택지의 식별자는 `ALL`, `NONE`, 결제 수단은 카드의 서버 번호라 지금 승인 요청 본문이 그대로 맞는다.
- `CheckoutDraft.Sheet` 에 `shipping` 을 더한다. 글은 80자 이하이고 숫자가 4개를 넘으면 버린다(주소 본문과 연락처를 막는다). 옛 초안에 칸이 없으면 null 이다.
- `CheckoutDrafts.readSheet` 가 `shipping` 을 읽는다.
- 쇼핑 플러그인 `Sheet` 에 선택 칸 `shipping` 을 더한다.

### 3. 테스트

`SubtaskProductOffersTest` 의 승인 카드 사례에 `facts`, `choices` 를, `CheckoutDraftShippingTest` 에 배송지 글 제외 규칙을 더한다. 플러그인은 타입 칸만 더하므로 플러그인 공통 검사로 확인한다.

### 4. 문서

`docs/features/connectors/naver-shopping/README.md` 의 주문서 준비 절에 배송지 한 줄.

## 검증

```bash
cd backend && ./gradlew :core:test --tests '*CheckoutDraftShippingTest' :app:test --tests '*SubtaskProductOffersTest' --tests '*CheckoutApprovalTest' --tests '*ProductOffersTest' --tests '*ContractPathsTest'
node scripts/checks/check-connectors.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `contracts/control-plane/common.yaml` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/dto/PurchaseApprovalView.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/dto/CheckoutDraft.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/CheckoutDrafts.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/connector/approval/application/SubtaskProductOffersTest.java` | 수정 |
| `connectors/naver-shopping/src/purchase-payment.ts` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/connector/offer/application/dto/CheckoutDraftShippingTest.java` | 신규 |
| `docs/features/connectors/naver-shopping/README.md` | 수정 |
| `docs/features/connectors/purchase-flow/tasks/pr6b-server/index.json` | 수정 (current_phase) |
