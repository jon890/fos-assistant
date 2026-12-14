# Phase 01. 선택 API와 금액 계산

**Execution profile**: deep

## 목표

선택 API와 금액 계산으로 사람의 선택을 요청 범위 안에서만 사용한다.

**범위 외**: 실제 제출과 인증 복구, 신규 접수 전환.

## 컨텍스트

**요구사항**: REQ9, REQ11, REQ14

**근거 문서**: `docs/features/connectors/purchase-flow/spec.md`, `docs/features/connectors/purchase-flow/design.md`

## 의도 메모

- 기존 카드에서 새 권한을 얻지 않도록 새 형식을 분리한다.

## 작업 항목

### 1. 선택 API와 금액 계산

OpenAPI 공통 응답에 선택 상태와 가린 결제 수단, 개정 및 증감액을 더하고 선택 응답을 선언한다. 새 경로와 요청은 실제 라우트를 구현할 때 계약부터 고친다. ProductOfferControllerTest는 이전 응답의 호환만 확인한다. 주문 합계와 청구액을 서버에서 계산하고 미확인 카드, 과도한 포인트, 품절과 예산 초과를 거절한다. 기존 응답은 그대로 둔다.

### 2. 회귀 검사

`ProductOfferControllerTest`, `LastChoiceTest`에서 인수 검증 계획의 해당 사례를 재현하고 기존 구매에서 새 선택이 나타나지 않는지 확인한다.

## 검증

```bash
pnpm --dir web contracts:lint
cd backend && orch slot heavy -- ./gradlew :core:test --tests "*LastChoiceTest" --tests "*ProductOfferControllerTest"
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `contracts/control-plane/common.yaml` | 수정 |
| `contracts/changes/purchase-last-choice-server.minor.md` | 신규 |
| `backend/build.gradle.kts` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/ProductOffers.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/connector/ProductOfferControllerTest.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/domain/LastChoice.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/connector/offer/domain/LastChoiceTest.java` | 신규 |
