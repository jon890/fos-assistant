# Phase 02. 막힌 주문서 준비 넘기기의 다시 하기

**Execution profile**: standard

## 목표

하위 작업의 주문서 준비가 막혀 생긴 넘기기를 "다시 하기" 로 닫으면 그 하위 작업이 같은 카드로 주문서 준비를 처음부터 다시 한다.

**범위 외**: 웹 단추(PR7b). 대화 turn 의 넘기기는 받지 않는다.

## 컨텍스트

**요구사항**: REQ15

**근거 문서**: `docs/features/connectors/purchase-flow/design.md` 의 "막힌 넘기기의 다시 하기"

- 넘기기 닫기는 `HandoffButtons.view` 가, 하위 작업의 넘기기 입력은 `ConnectorSubtaskWaits.handoffInput` 이 만든다.
- 준비 중 넘기기는 `CheckoutDrafts.prepareLocked` 가 `CheckoutDraft.handoffId` 로 기억한다. 닫힌 결과가 `DONE` 이면 이어 간다.
- `connector_action.handoff_outcome` 은 `VARCHAR(20)` 이라 `RETRY` 에 마이그레이션이 필요 없다.

## 작업 항목

### 1. 계약

`contracts/control-plane/chat.yaml` 의 `HandoffCloseRequest.outcome` 에 `RETRY` 를 더한다.

### 2. 코드

- `HandoffCloseOutcome.RETRY`, `HandoffOutcome.RETRY` 를 더한다.
- `HandoffButtons.view`: `RETRY` 는 하위 작업의 넘기기면서 주문서 준비 넘기기일 때만 받는다. 아니면 `VALIDATION_FAILED`. 받으면 `RETRY` 로 닫고 `RESUMED` 를 준다.
- `ConnectorSubtaskWaits.handoffInput`: `RETRY` 로 닫힌 넘기기는 설계의 다시 하기 글(카드 번호 포함)을 준다. 카드 번호는 `SubtaskOfferWaits` 가 그 넘기기를 기억한 카드에서 찾는다.
- `CheckoutDrafts.prepareLocked`: 기억한 넘기기가 `RETRY` 로 닫혔으면 상품 탭과 넘기기를 비우고 같은 시작 시각(같은 30분)으로 `START` 부터 다시 한다.

### 3. 테스트

`SubtaskProductOffersTest` 에 다시 하기 사례, 하위 작업이 아닌 넘기기 거절 사례를 더한다.

### 4. 문서

`backend/docs/data-schema.md` 의 `handoff_outcome` 값.

## 검증

```bash
cd backend && ./gradlew :app:test --tests '*SubtaskProductOffersTest' --tests '*ContractPathsTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `contracts/control-plane/chat.yaml` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/dto/HandoffCloseOutcome.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/action/domain/type/HandoffOutcome.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/HandoffButtons.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/ConnectorSubtaskWaits.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/SubtaskOfferWaits.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/CheckoutDrafts.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/dto/CheckoutDraft.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/connector/approval/application/SubtaskProductOffersTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/connector/handoff/application/HandoffButtonsConnectTest.java` | 수정 (생성자 인자) |
| `backend/core/src/test/java/com/bifos/assistant/connector/handoff/application/HandoffButtonsLoginTabTest.java` | 수정 (생성자 인자) |
| `backend/docs/data-schema.md` | 수정 |
| `docs/features/connectors/purchase-flow/tasks/pr6b-server/index.json` | 수정 (current_phase) |
