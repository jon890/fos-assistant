# Phase 03. 후보와 미리 읽기 및 선택을 봉인해 같은 일 재개

**Execution profile**: deep

## 목표

후보와 미리 읽기 및 선택을 봉인해 같은 일 재개로 사람의 선택을 요청 범위 안에서만 사용한다.

**범위 외**: 실제 제출과 인증 복구, 신규 접수 전환.

## 컨텍스트

**요구사항**: REQ4, REQ6, REQ8, REQ9, REQ11, REQ14, REQ15

**근거 문서**: `docs/features/connectors/purchase-flow/spec.md`, `docs/features/connectors/purchase-flow/design.md`

## 의도 메모

- 기존 카드에서 새 권한을 얻지 않도록 새 형식을 분리한다.

## 작업 항목

### 1. 후보와 미리 읽기 및 선택을 봉인해 같은 일 재개

계약에서 preview, commit-choice, confirm-price의 요청과 경로를 먼저 추가하고 같은 경로를 ProductOfferController에 구현한다. 두 경로의 후보를 같은 작업에 한 번만 받아 봉인한다. 화면에서 개정을 대조하고 미리 읽기와 확정, 인상 수락을 구별한다. 다른 작업과 지난 조회는 무시하고 취소, 만료와 다시 찾기에서 권한을 종료한다. 전환 전에는 도구를 숨긴다. 기존 화면이 계약 검사를 통과하도록 ProductOffer에 선택 필드 타입만 연결한다.

### 2. 회귀 검사

`SubtaskProductOffersTest`, `ProductOfferControllerTest`에서 이전 API와의 상호 거절, 타인과 만료된 요청, 중복 요청 및 역순 응답을 검사한다. 인수 검증 계획의 해당 사례를 재현하고 기존 구매에서 새 선택이 나타나지 않는지 확인한다.

생성자에 추가한 구매 접수와 후보 포트는 `McpContentDraftSnapshotsTest`, `McpWorkTreeCheckTreeTest`, `McpFileSpaceReadTreeTest`에서도 연결한다. `LastChoiceTest`에서 단계별 기한을 검사하고, `SubtaskProductOffersTest`에서 재선택 시 이전 카드의 권한을 닫는지 확인한다.

## 검증

```bash
pnpm --dir web contracts:lint
orch slot heavy -- pnpm --dir web test:browser product-offer-card.spec.ts purchase-steps.spec.ts payment-keypad.spec.ts
cd backend && orch slot heavy -- ./gradlew :app:test --tests "*SubtaskProductOffersTest" --tests "*ProductOffersTest" --tests "*ContractPathsTest" :core:test --tests "*ProductOfferControllerTest" --tests "*McpContentDraftSnapshotsTest" --tests "*McpWorkTreeCheckTreeTest" --tests "*McpFileSpaceReadTreeTest" --tests "*LastChoiceTest"
orch slot heavy -- node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/app/src/test/java/com/bifos/assistant/connector/approval/application/SubtaskProductOffersTest.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/CheckoutDrafts.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/ChoiceCards.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/ChoiceReports.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/LastChoiceOffers.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/ProductOfferIntakeService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/ProductOffers.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/SelectedOfferApprovals.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/SubtaskOfferWaits.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/domain/LastChoice.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/domain/ProductOffer.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/presentation/ProductOfferController.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpToolCatalog.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/port/PurchaseCandidates.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/presentation/McpController.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/infra/DelegatedSubtaskRepository.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/connector/ProductOfferControllerTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/connector/offer/domain/LastChoiceTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/McpContentDraftSnapshotsTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/McpWorkTreeCheckTreeTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/presentation/McpFileSpaceReadTreeTest.java` | 수정 |
| `contracts/control-plane/connectors.yaml` | 수정 |
| `contracts/control-plane/openapi.yaml` | 수정 |
| `docs/features/connectors/purchase-flow/design.md` | 수정 |
| `web/src/lib/product-offer.ts` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
