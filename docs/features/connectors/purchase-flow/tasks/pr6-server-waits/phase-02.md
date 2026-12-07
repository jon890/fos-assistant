# Phase 02. 그만두기와 다시 하기가 하위 작업의 카드를 끝내고, 카드의 취소와 그만두기가 그 줄을 그만둔다

**Execution profile**: standard

## 목표

하위 작업을 그만두거나 `replaces` 로 다시 할 때 그 하위 작업의 열린 카드, 시간이 지난 카드, 결제 승인 전에 고른 카드가 `CANCELLED` 가 되고 준비 권한이 끝난다. 하위 작업 카드의 "취소" 와 구매 승인 "그만두기" 는 그 줄을 그만둔다. 그만둔 줄의 카드로는 구매 승인을 받지 않는다.

**범위 외**: 조용한 고르기(phase 3).

## 컨텍스트

- 정리 규칙은 `docs/features/connectors/purchase-flow/design.md` 의 "그만두기와 다시 하기의 카드 정리" 문단이다.
- 모든 그만두기와 `replaces` 는 `SubtaskScheduler.cleanUpStopped` 에서 `SubtaskWaits.close(userId, subtaskId)` 를 부른다. 그 구현이 `ConnectorSubtaskWaits.close` 다.
- `ProductOffer.cancel` 은 지금 `OPEN` 만 받는다. 사람의 취소 API(`ProductOffers.cancel`)는 지금처럼 수명 안의 `OPEN` 만 받는다.
- 준비 권한은 봉인한 `CheckoutDraft` 다. `CheckoutDraft.end()` 로 끝내고 `CheckoutDrafts.seal` 로 다시 봉인한다. `CheckoutPreparationGrants.find` 는 `ended` 인 권한으로 쓰기를 주지 않는다.
- 하위 작업 그만두기 서비스는 `SubtaskScheduler.stopInConversation(userId, conversationId, subtaskId)` 다. 하위 작업 상태는 `DelegatedSubtaskRepository` 로 읽는다(`connector` 가 이미 쓴다).
- 구매 승인 결정은 `ProductOffers.decidePurchase` 가 사용자 행을 잠근 뒤 `CheckoutDrafts.decide` 를 부른다. `STOP` 은 결정 enum `PurchaseApprovalDecision.Decision` 의 값이다.

**요구사항**: REQ6, REQ14

**근거 문서**: `docs/features/connectors/purchase-flow/design.md`, `docs/features/agent/multi-task-card/design.md`

## 의도 메모

- 카드 정리는 카드 줄을 하나씩 잠그는 짧은 트랜잭션으로 한다. 넘기기 정리와 같은 자리(트랜잭션 밖)에서 부른다.
- 취소와 그만두기 순서는 카드를 먼저 끝내고 줄 그만두기를 부른다. 줄 그만두기의 정리는 이미 끝난 카드를 건너뛴다.

## 작업 항목

### 1. `ProductOffer.closeForStop(Instant now)`

`OPEN`(수명과 상관없이), `EXPIRED`, 승인 줄이 없는 `CHOSEN` 을 `CANCELLED` 로 바꾸고 바꿨는지 돌려준다. 그 밖은 그대로 둔다. `OfferStatus` 와 클래스 주석의 "한 번만 바뀐다" 문장을 고친다.

### 2. `SubtaskOfferWaits.close(userId, subtaskId)`

그 하위 작업 카드마다 줄을 잠그고 `closeForStop` 이 참이면 준비 권한을 끝내고(`CheckoutDrafts.endForStop`), 커밋 뒤 카드 사건을 낸다. `ConnectorSubtaskWaits.close` 가 넘기기 정리 뒤에 부른다.

### 3. 취소, 그만두기, 그만둔 줄의 승인 거절

- `ProductOffers.cancel` 이 끝낸 카드가 하위 작업의 카드면 `stopInConversation` 을 부른다.
- `decidePurchase` 는 카드 줄을 잠근 뒤 그 하위 작업이 `STOPPED` 면 `PRODUCT_OFFER_NOT_OPEN` 으로 거절한다. 결정이 `STOP` 이고 하위 작업의 카드면 커밋 뒤 `stopInConversation` 을 부른다.

### 4. 테스트(`SubtaskProductOffersTest`)

- 그만두기 뒤 열린 카드, 시간이 지난 카드, 승인 전 `CHOSEN` 카드가 `CANCELLED` 이고 그 카드의 고르기가 `PRODUCT_OFFER_NOT_OPEN` 이다.
- 최종 결제 승인이 꺼진 동안 사람이 고른 카드의 줄을 그만두면 같은 대화에서 카드 번호 없이 `approval_resume` 을 불러도 주문서 채우기 승인 줄이 열리지 않는다.
- `replaces` 로 같은 줄을 다시 하면(`SubtaskScheduler.cleanUpStopped` 를 같은 줄로 부른다) 옛 시간 지남 카드가 `CANCELLED` 이고 그 줄의 기다림이 막지 않는다.
- 카드 취소가 그 줄만 그만두고 새 사용자 메시지와 turn 이 없으며, 끝난 하위 작업이 없으면 결과 답 묶음(`result_delivery`)도 없다. 하위 작업이 아닌 카드의 취소는 지금과 같다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :app:test --tests 'com.bifos.assistant.connector.approval.application.SubtaskProductOffersTest' --tests 'com.bifos.assistant.connector.approval.application.ProductOffersTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/domain/ProductOffer.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/domain/type/OfferStatus.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/SubtaskOfferWaits.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/CheckoutDrafts.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/ProductOffers.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/ConnectorSubtaskWaits.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/application/port/SubtaskWaits.java` | 수정 (close 설명) |
| `backend/app/src/test/java/com/bifos/assistant/connector/approval/application/SubtaskProductOffersTest.java` | 수정 |
