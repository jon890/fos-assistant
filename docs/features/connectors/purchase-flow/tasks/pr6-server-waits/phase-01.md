# Phase 01. 하위 작업이 띄운 고르기 카드를 그 하위 작업의 기다림으로 읽는다

**Execution profile**: standard

## 목표

하위 작업의 실행이 띄운 상품 고르기 카드와 구매 승인 카드가 열려 있으면 그 하위 작업이 끝나지 않고 `PAUSED` 로 멈추고, 수명이 지나면 시간 지남으로 멈추며, 사람이 기준 실행 뒤에 고르면 고른 값이 다시 실행의 입력이 되게 한다. 카드 응답은 줄 상태와 카드 상태 `TIMED_OUT` 과 줄의 `offerIds` 를 낸다.

**범위 외**: 카드 정리(phase 2), 조용한 고르기와 다시 실행 청하기(phase 3), 다시 찾기와 `RETRIED`(뒤 PR).

## 컨텍스트

- 기다림 규칙 표는 `docs/features/connectors/purchase-flow/design.md` 의 "PR6 카드 한 장(서버)" 첫 표와 그 아래 "구매 승인 카드도 같은 표를 쓴다" 문단이다. 시간 지남과 카드 응답 값은 `docs/features/agent/multi-task-card/design.md` 의 "플러그인 카드 기다림과 단계 보기(2026-12-07)" 다.
- 지금 기다림은 `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/ConnectorSubtaskWaits.java` 가 넘기기와 승인 줄(`connector_action`)만 읽는다. `read(subtaskId, since)` 가 `SubtaskWaitState(human, executing, inputs)` 를 만든다.
- 실행 끝의 전이(`backend/core/src/main/java/com/bifos/assistant/orchestration/application/Subtasks.java`)와 다시 실행(`resumeIfReady`)은 `SubtaskWaitState.blocked()` 만 본다. `DelegatedAsks.merge` 가 새 상태를 만들 때 값을 옮긴다.
- 카드의 줄 상태는 `WorkCardState.line`, 카드 상태는 `WorkCardState.card` 가 계산하고, `WorkTaskCards.card` 가 줄의 판정 줄로 `needsAction` 을 정한다.
- 카드 줄은 `product_offer.origin_execution_id` 의 실행에 `subtask_id` 가 있으면 그 하위 작업의 카드다. `ConnectorHandoffRepository.findOfSubtask` 의 `exists` 조회를 본뜬다.
- 고른 값 JSON(`product_offer.choice`)의 `chosen_at` 이 고른 시각이다. 고른 주체 `by` 는 phase 3 과 4 가 적는다. 이 phase 는 `by` 가 없으면 사람이 고른 것으로 본다.
- 구매 승인 카드는 `CheckoutDrafts.read(offer)` 의 `CheckoutDraft` 다. `sheet` 가 있고 `ended` 가 거짓이면 승인을 기다리는 카드이고 `expiry()` 가 수명이다. `ended` 면 승인 줄(`connector_action`)이 기다림을 맡는다.

**요구사항**: REQ14, REQ15

**근거 문서**: `docs/features/connectors/purchase-flow/design.md`, `docs/features/agent/multi-task-card/design.md`

## 의도 메모

- 카드 읽기는 `connector.offer` 의 새 클래스가 갖고 `ConnectorSubtaskWaits` 는 결과를 합친다. `ConnectorSubtaskWaits` 가 276줄이고 카드 규칙은 상품 카드만의 값이라 나눈다.
- 시간 지남은 저장 상태를 늘리지 않는다. 읽을 때 `expires_at` 과 `CheckoutDraft.expiry()` 로 계산한다.
- `SubtaskLineState.open()` 은 `TIMED_OUT` 에 참을 준다(끝나지 않은 줄). 카드를 진행 중으로 만드는 판정은 새 `moving()` 이 하고 `TIMED_OUT` 에 거짓을 준다. 시간 지남 줄만 남은 카드가 진행 중으로 보이지 않게 한다.
- `product_offer.origin_execution_id` 에 인덱스를 더하지 않는다. 카드 줄은 대화와 사용자 정리로 지워져 사용자마다 몇십 줄이고, 조회는 `agent_execution.subtask_id` 인덱스에서 시작하는 join 으로 쓴다.

## 작업 항목

### 1. `SubtaskWaitState` 에 `timedOut`

- 네 번째 칸 `boolean timedOut` 을 더하고 `blocked()` 를 `human || executing || timedOut` 로 바꾼다. 지금 세 칸 생성자는 `timedOut=false` 로 남긴다.
- `DelegatedAsks.merge` 가 `base.timedOut()` 을 옮긴다.

### 2. 하위 작업의 카드 읽기 `SubtaskOfferWaits`(신규, `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/SubtaskOfferWaits.java`)

- `ProductOfferRepository` 에 `findOfSubtask(Long subtaskId)` 와 `findOfSubtasks(Collection<Long>)`(카드와 그 하위 작업 번호, 번호 순)를 더한다. 둘 다 `AgentExecution` 과 join 해 손자 실행이 띄운 카드도 그 하위 작업의 것으로 센다.
- `State of(Long subtaskId, Instant since)` 는 위 설계 표대로 `human`, `timedOut`, `inputs` 를 만든다. 사람이 고른 카드의 입력 글은 설계 표의 글에 고른 판매처, 옵션, 수량, 예상 합계를 붙인다. 판매처와 옵션 글은 외부 데이터라고 밝힌다.
- `Map<Long, Line> lines(Collection<Long> subtaskIds)` 는 카드 응답용으로 하위 작업마다 카드 공개 번호 목록과 `human`, `timedOut` 을 준다. 기다림(`of`)과 같은 범위의 카드를 본다.

### 3. `ConnectorSubtaskWaits` 가 카드 기다림을 합친다

`read` 끝에서 `SubtaskOfferWaits.of` 의 값을 `human`, `timedOut`, `inputs` 에 합친다.

### 4. 카드 응답의 `TIMED_OUT` 과 `offerIds`

- `SubtaskLineState` 와 `TaskCardState` 에 `TIMED_OUT` 을 더한다. `WorkCardState.line` 은 `PAUSED` 이고 사람 손이 없고 시간 지남이면 `TIMED_OUT` 이다. `WorkCardState.card` 는 확인 필요가 없고, 열린 줄이 없고, 결과 답을 쓰는 중이 아니며 `TIMED_OUT` 줄이 있으면 `TIMED_OUT` 이다.
- `WorkTaskCards.card` 는 카드의 사람 손을 `needsAction` 에 더하고, `SubtaskLineView` 에 `offerIds` 를 넣는다. `WorkTaskCards.build` 가 그 대화의 하위 작업 번호로 `SubtaskOfferWaits.lines` 를 부른다. 카드가 있는 하위 작업 하나짜리 일은 넘기기나 승인 줄처럼 30초를 기다리지 않고 곧바로 카드다. `DelegatedTaskCards` 는 상한(500줄)에 가까워 고치지 않는다.
- `contracts/control-plane/chat.yaml` 의 줄 상태와 카드 상태 enum 에 `TIMED_OUT`, 줄에 `offerIds` 를 더한다.

### 5. 테스트

- `WorkCardStateTest`: 시간 지남 줄과 카드, 사람 손이 함께면 확인 필요가 먼저인 사례.
- `SubtaskProductOffersTest`(신규): 하위 작업 실행이 카드를 띄우면 기다림이 사람 손이고 줄이 확인 필요, `offerIds` 에 그 카드가 있으며 하나짜리 일도 곧바로 카드다. 수명이 지나면 시간 지남이고 줄과 카드가 `TIMED_OUT` 이다. 기준 실행 뒤에 사람이 고르면 입력에 고른 판매처와 합계가 있고, 기준 실행 앞에 고른 것은 다시 넣지 않는다. 구매 승인 카드의 수명 안과 지남은 phase 3 의 메시지 없는 준비가 들어온 뒤 phase 3 테스트에서 본다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests 'com.bifos.assistant.connector.handoff.application.WorkCardStateTest' :app:test --tests 'com.bifos.assistant.connector.approval.application.SubtaskProductOffersTest' --tests 'com.bifos.assistant.connector.handoff.WorkTaskCardsTest' --tests 'com.bifos.assistant.connector.handoff.DelegatedTaskCardsTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/orchestration/application/dto/SubtaskWaitState.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/application/DelegatedAsks.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/infra/ProductOfferRepository.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/SubtaskOfferWaits.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/ConnectorSubtaskWaits.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/dto/SubtaskLineState.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/dto/TaskCardState.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/dto/SubtaskLineView.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/WorkCardState.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/WorkTaskCards.java` | 수정 |
| `contracts/control-plane/chat.yaml` | 수정 |
| `contracts/changes/purchase-pr6-server.major.md` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/domain/type/OfferPicker.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/connector/handoff/application/WorkCardStateTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/connector/approval/application/SubtaskProductOffersTest.java` | 신규 |
| `backend/app/src/test/java/com/bifos/assistant/connector/approval/application/ProductOffersTest.java` | 수정 (카탈로그 도우미 공개 범위) |
