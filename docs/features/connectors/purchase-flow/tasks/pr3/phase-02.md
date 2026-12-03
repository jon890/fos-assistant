# Phase 02. Control Plane 의 product_offer 와 connector.offer

**Execution profile**: standard

## 목표

모델의 `prepare_offer` 호출을 가로채 대시보드 준비 경로로 부르고 결과를 `product_offer` 줄로 남긴다. 대화의 카드 목록, 고르기, 취소 API 를 연다.

**범위 외**: 고르기 뒤의 사용자 메시지와 한 번 승인(PR4), 플러그인의 카드 도구와 웹 카드(PR3b).

## 컨텍스트

**요구사항**: REQ3, REQ6

**근거 문서**: `docs/features/connectors/purchase-flow/design.md` 의 "PR3 상품 고르기 카드", "실패와 일관성"

- 새 하위 기능 `connector.offer` 를 `approval` 바로 위에 둔다(`SubFeatureOrder`, `backend/docs/adr/ADR-20261015-package-layout.md` 의 "하위 기능" 표). `offer` 는 `approval` 의 준비 경로를 부르고, `approval` 의 정책 판정은 `approval.application.port.ProductOfferIntake` 로만 `offer` 를 부른다.
- 가로채기 자리는 `ConnectorPolicyService` 의 금융 가로채기 바로 앞이다. `attendedOnlyDenied` 와 살펴보기 트리는 지금처럼 막는다.
- 고르기(`choose`)는 줄 잠금 아래 `OPEN` 이고 수명 안일 때만 `CHOSEN` 으로 바꾸고 `choice` 를 적는다. 그 뒤 트랜잭션 밖에서 지금 준비 경로(`ConnectorFinancialProducer`)를 그 판매처의 주소, 옵션 글, 수량으로 불러 승인 카드(`PENDING`)를 열고 `action_id` 를 적는다. 준비가 거절되면 줄을 `OPEN` 으로 되돌리고 오류로 답한다.
- 준비 경로는 Hermes session 키 대신 카드의 실행으로 부르는 입구를 더한다. 중복 키는 `offer:<공개 번호>` 의 해시다.
- 예상 합계는 `(price_krw + 고른 옵션 extra_krw 합(null 은 0)) × 수량 + 기본 배송비`, `free_over_krw` 이상이면 배송비 0 이다. 사례 표 `test/resources/offer-total-v1.json` 을 Java 와 웹이 함께 검사한다.

## 의도 메모

- 스냅샷은 `TextCipher` 로 봉인한다. 암호화가 꺼져 있으면 카드를 만들지 않는다(구매 줄과 같다).
- 마이그레이션은 예약한 `V20261201234832__product_offer.sql` 이다.

## 작업 항목

### 1. 테이블과 엔티티

`backend/src/main/resources/db/migration/V20261201234832__product_offer.sql`, `connector/offer/domain/ProductOffer.java`, `domain/type/OfferStatus.java`, `infra/ProductOfferRepository.java`.

### 2. 만들기, 조회, 고르기, 취소

`connector/offer/application/ProductOfferIntakeService.java`(포트 구현), `ProductOffers.java`(조회, 고르기, 취소), `OfferSnapshot.java`(모양 검사와 예상 합계), `connector/offer/presentation/ProductOfferController.java`, `ProductOfferDtos.java`. 오류 코드 `PRODUCT_OFFER_NOT_FOUND`, `PRODUCT_OFFER_NOT_OPEN`, `PRODUCT_OFFER_INVALID_CHOICE`, `PRODUCT_OFFER_PREPARE_FAILED`.

### 3. 기존 코드

`ConnectorPolicyService`(포트 호출), `ConnectorFinancialProducer`(카드 실행으로 부르는 입구), `ConnectorExecutionGuard`(`offer_tool` 키 허용), `HermesConnectorClient` 와 `HttpHermesConnectorGuard`(offer 준비 HTTP, 긴 시간 제한), `ErrorCode`, `SubFeatureOrder`.

### 4. 정리와 화면 갱신

- 사용자 정리와 대화 정리에서 카드 줄을 지운다(`backend/src/test/resources/purge/tables.tsv`, `fixture.sql`). 스냅샷에 지난 구매가가 있어 감사 기록으로 남기지 않는다.
- 카드를 만들거나 고르거나 취소하면 그 대화에 지금 승인 사건(`approval`)을 내 화면이 카드 목록을 다시 읽게 한다.
- 수명이 지난 `OPEN` 줄은 읽을 때 `EXPIRED` 로 보이고, 고르기가 오면 `EXPIRED` 로 적는다.

### 5. 테스트

- `ProductOffersTest`: 만들기, 조회, 고르기, 두 번 고르기 거절, 수명 지남 거절, 취소, 취소 뒤 고르기 거절, 다른 사용자 거절
- 서버 쪽 고르기 거절: 그 판매처에 없는 옵션 값, 품절 값, 옵션을 모르는 판매처, 범위 밖 판매처 번호, 수량 0 과 100
- 정책 판정: 살펴보기 트리와 사람이 없는 실행의 `prepare_offer` 는 카드를 만들지 않는다
- `OfferSnapshotTest`(두 사례 표), `ProductOfferControllerTest`, `PurgeClassificationTest`

## 검증

```bash
cd backend && ./gradlew test --tests '*ProductOffer*' --tests '*OfferSnapshot*' --tests '*ConnectorPolicyService*' --tests '*ArchitectureRules*' --tests '*PurgeClassification*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/resources/db/migration/V20261201234832__product_offer.sql` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/offer/**` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/**` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/financial/application/ConnectorExecutionGuard.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/hermes/**` | 수정 |
| `backend/src/main/java/com/bifos/assistant/shared/error/ErrorCode.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/architecture/SubFeatureOrder.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/offer/**` | 신규 |
| `backend/docs/adr/ADR-20261015-package-layout.md` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
| `backend/src/test/resources/purge/tables.tsv` | 수정 |
| `backend/src/test/resources/purge/fixture.sql` | 수정 |
| `test/resources/offer-total-v1.json` | 신규 |
