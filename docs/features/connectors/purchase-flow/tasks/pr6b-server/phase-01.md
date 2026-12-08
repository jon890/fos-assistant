# Phase 01. 시간이 지난 하위 작업 카드의 다시 찾기

**Execution profile**: standard

## 목표

하위 작업이 띄운 상품 카드나 구매 승인 카드의 수명이 지나 그 하위 작업이 멈췄을 때, 사용자가 "다시 찾기" 로 그 하위 작업을 다시 실행하게 한다.

**범위 외**: 웹의 단추(PR7b), 넘기기 `RETRY`(phase-02), 승인 카드 칸(phase-03).

## 컨텍스트

**요구사항**: REQ15

**근거 문서**: `docs/features/connectors/purchase-flow/design.md` 의 "PR6 카드 한 장(서버)" 첫 표와 "다시 찾기", 스펙 `docs/features/connectors/purchase-flow/spec.md`

- 카드의 기다림 판정은 `SubtaskOfferWaits.waitOf` 가, 카드 사건으로 다시 실행을 청하는 일은 `ConnectorSubtaskResumeListener` 가 한다.
- 고르기(`ProductOffers.choose`)와 같은 잠금 순서(대화 줄, 카드 줄)를 쓴다.
- `product_offer.status` 는 `VARCHAR(16)` 이라 `RETRIED` 에 마이그레이션이 필요 없다.

## 작업 항목

### 1. 계약

`contracts/control-plane/connectors.yaml` 에 `POST /api/v1/product-offers/{offerId}/retry` 를, `openapi.yaml` 에 그 참조를 더한다. `common.yaml` 의 `OfferView.status` 설명에 `RETRIED` 를 적는다.

### 2. 도메인과 서비스

- `OfferStatus` 에 `RETRIED` 를 더하고 `ProductOffer` 의 상태 전이 주석과 `retry(String choice)` 를 더한다. 수명이 지난 `OPEN`, `EXPIRED`, `CHOSEN` 에서만 바꾼다.
- `ProductOffers.retry(user, offerId)`: 잠근 뒤 카드가 시간 지남이고(수명이 지난 `OPEN`, `EXPIRED`, 수명이 지난 구매 승인 개정) 그 하위 작업이 `PAUSED` 일 때만 `RETRIED` 로 바꾸고 `choice.retried_at` 을 적는다. 구매 승인 카드면 준비 권한을 끝낸다. 커밋 뒤 카드 사건을 낸다. 그 밖이면 바꾸지 않고 지금 카드를 돌려준다.
- `SubtaskOfferWaits.waitOf`: `RETRIED` 이고 `retried_at` 이 기준 실행 뒤면 끝난 기다림이고 입력은 설계의 다시 찾기 글이다.
- `ProductOfferController` 에 경로를 더한다.

### 3. 테스트

`SubtaskProductOffersTest` 에 다시 찾기 사례(두 번 눌러도 한 번, 입력 글, 기준 실행 앞, 수명 안이나 멈추지 않은 줄은 그대로, 구매 승인 카드)를 더한다.

### 4. 문서

`backend/docs/data-schema.md` 의 `product_offer.status` 값과 `choice.retried_at`.

## 검증

```bash
cd backend && ./gradlew :app:test --tests '*SubtaskProductOffersTest' --tests '*ContractPathsTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `contracts/control-plane/connectors.yaml` | 수정 |
| `contracts/control-plane/openapi.yaml` | 수정 |
| `contracts/control-plane/common.yaml` | 수정 |
| `contracts/changes/purchase-pr6b-server.minor.md` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/domain/type/OfferStatus.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/domain/ProductOffer.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/ProductOffers.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/SubtaskOfferWaits.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/CheckoutDrafts.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/presentation/ProductOfferController.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/connector/approval/application/SubtaskProductOffersTest.java` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
| `docs/features/connectors/purchase-flow/tasks/pr6b-server/index.json` | 수정 (current_phase) |
