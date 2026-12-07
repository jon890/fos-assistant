# Phase 03. 하위 작업의 카드를 사람이 고르면 대화 메시지 없이 이어 가고, 접기는 같은 일의 카드만 접는다

**Execution profile**: standard

## 목표

하위 작업이 띄운 카드에서 사람이 판매처를 고르면 사용자 메시지와 turn 을 만들지 않고 `choice.by` 를 `USER` 로 적은 뒤 그 하위 작업의 다시 실행을 청한다. 새 카드는 같은 하위 작업(또는 하위 작업이 아닌 실행)의 열린 카드만 접는다.

**범위 외**: 담당의 `pick`(phase 4).

## 컨텍스트

- 규칙은 `docs/features/connectors/purchase-flow/design.md` 의 "사람이 고를 때" 와 "접기 범위" 다.
- 지금 `ProductOffers.choose` 는 `ChatTurnRunner.runCardTurn` 으로 사용자 메시지와 turn 을 만든다. 고른 값 JSON 에 `chosen_message_id` 를 적고, `CheckoutDrafts.prepareLocked` 가 그 메시지가 부른 실행의 질문 메시지인지 본다.
- 카드가 바뀌면 `ProductOfferIntakeService.publishAfterCommit` 이 커밋 뒤 `ConnectorActionChanged(conversationId, offerPublicId)` 를 낸다. `ConnectorSubtaskResumeListener` 는 그 번호로 승인 줄만 찾는다.
- 접기는 `ProductOfferIntakeService.create` 가 `lockOpenOfConversation` 로 대화의 열린 카드를 모두 접는다.

**요구사항**: REQ14

**근거 문서**: `docs/features/connectors/purchase-flow/design.md`

## 의도 메모

- 새 사건(`ProductOfferChanged`)을 만들지 않고 이미 내는 `ConnectorActionChanged` 를 쓴다(사용자 확인 2026-12-07). 설계의 그 문장을 이 phase 에서 고친다.
- 메시지 없는 고르기의 준비 권한은 부른 실행이 그 카드의 하위 작업 실행인지로 확인한다.

## 작업 항목

### 1. `ProductOffers.choose` 의 하위 작업 길

카드의 실행에 `subtask_id` 가 있으면 대화 줄과 카드 줄을 잠근 트랜잭션에서 고른 값(`by: USER`, `chosen_at`, 최종 승인이면 `final_purchase`)만 적고 커밋 뒤 사건을 낸다. 사용자 메시지와 turn 을 만들지 않는다. 지금 길도 `by: USER` 를 적는다. 화면에 보내는 `choice` 에는 `by` 를 남긴다.

### 2. `CheckoutDrafts.prepareLocked` 와 `approval_resume` 의 카드 범위

- `chosen_message_id` 가 없는 카드는 부른 실행과 카드 실행의 `subtaskId` 가 둘 다 있고 같거나, 둘 다 하위 작업이 아니고 실행 트리의 루트(`treeRootId`)가 같을 때만 준비를 시작한다. 둘 다 null 인 것만으로 허용하지 않는다. 판정은 `CheckoutDrafts` 가 500줄을 넘지 않게 작은 정적 메서드로 둔다.
- `OfferApprovals.find` 에 부른 실행의 하위 작업 번호를 넘긴다. `SelectedOfferApprovals.find` 는 카드 번호가 있든 없든 그 카드 실행의 하위 작업이 부른 실행과 같은 카드(둘 다 없음 포함)만 돌려준다. 접기 범위를 좁히면 한 대화에 여러 줄의 카드가 살아 있어 다른 줄의 고른 카드를 잡지 않게 한다.

### 3. `ConnectorSubtaskResumeListener`

승인 줄이 없으면 같은 번호의 카드를 찾아 그 실행의 하위 작업에 `requestResume` 을 청한다.

### 4. 접기 범위

`ProductOfferIntakeService.create` 는 새 카드 실행의 `subtask_id` 와 같은 값(둘 다 없음 포함)의 실행이 띄운 열린 카드만 접는다.

### 5. 문서와 테스트

- `design.md` 의 "사람이 고를 때" 의 사건 이름 문장을 `ConnectorActionChanged` 로 고친다.
- `SubtaskProductOffersTest`: 하위 작업 카드를 고르면 사용자 메시지 수가 같고 turn 이 없으며 `by` 가 `USER` 이고 다시 실행이 청해진다. 그 하위 작업의 다시 실행 입력(`SubtaskWaits.resumeInput`)에 고른 판매처와 합계가 있다. 같은 대화의 다른 일 카드는 접지 않고 같은 하위 작업의 앞 카드는 접는다.
- 최종 결제 승인이 켜진 하위 작업 카드를 사람이 고른 뒤 같은 하위 작업 실행이 `approval_resume(offer)` 를 부르면 메시지 없이 준비가 시작되고, 다른 하위 작업의 실행은 같은 카드를 준비하지 못한다. 준비가 구매 승인 카드를 띄우면 기다림이 사람 손이고, 수명(30분)이 지나면 시간 지남이다.
- 같은 대화에 다른 줄이 고른 카드가 있을 때 카드 번호 없는 `approval_resume` 이 그 카드로 승인 줄을 열지 않는다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :app:test --tests 'com.bifos.assistant.connector.approval.application.SubtaskProductOffersTest' --tests 'com.bifos.assistant.connector.approval.application.ProductOffersTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/ProductOffers.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/CheckoutDrafts.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/ProductOfferIntakeService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/infra/ProductOfferRepository.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/ConnectorSubtaskResumeListener.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/approval/application/port/OfferApprovals.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorApprovalResume.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/SelectedOfferApprovals.java` | 수정 |
| `docs/features/connectors/purchase-flow/design.md` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/connector/approval/application/SubtaskProductOffersTest.java` | 수정 |
