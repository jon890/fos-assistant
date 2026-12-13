# Phase 01. 결제 묶음의 저장 칸과 주문 대조 함수

**Execution profile**: standard

## 목표

결제 묶음 상태를 넘기기 줄(`connector_action`)의 칸에 봉인해 두고, 내역 보고를 승인값이나 주문서 요약과 대조해 있음, 없음, 애매, 읽지 못함을 정하는 순수 함수를 만든다.
뒤 phase 의 모든 전이가 이 칸과 함수를 쓴다.

**범위 외**: 묶음을 만들고 바꾸는 서비스(`PaymentFlows`)는 phase 02 다. 시계 칸(`payment_clock_from`, `payment_reminded`)과 `follow_up.payment_action_id` 는 PR2 다.

## 컨텍스트

**요구사항**: REQ2, REQ3 (내역 대조 규칙)

**근거 문서**: `docs/features/connectors/payment-handoff/design.md` 의 "결제 묶음과 승인값의 보관", "내역 대조와 날짜만 보이는 주문", 설계 DECISION1~3, DECISION16, DECISION27

- 마이그레이션 번호는 예약했다: `backend/core/src/main/resources/db/migration/V20261206142819__payment_handoff_columns.sql`. DDL 만 둔다(`backend/docs/data-schema.md` 의 "마이그레이션 작성 규칙").
- 암호문 칸은 `event_watch_state` 처럼 JSON 이 아니라 `TEXT` 다. 봉인은 `TextCipher.seal(userId, aad, plain)` 과 `open(keyId, userId, aad, sealed)` 다. AAD 는 `connector_action:<id>:column:payment_flow:user:<user_id>` 다. `connector_action_execution.resubmit_evidence` 는 같은 줄의 `content_key_id` 와 지금 실행 줄 AAD 규칙(`ConnectorExecutionSnapshot.openColumn`)에 칸 이름 `resubmit_evidence` 를 넣는다.
- 대화 정리는 `ConnectorActionRepository.eraseBodiesOf` 와 `ConnectorActionExecutionRepository.eraseBodiesOf` 의 JPQL update 다. 두 곳에 새 암호문 칸과 `payment_wait_since` 를 함께 비운다.
- 새 하위 기능 `connector.payment` 는 `connector` 하위 기능 순서의 맨 위에 둔다(설계 DECISION37). `SubFeatureOrder` 와 ADR-20261015 / package-layout 의 표에 더한다. 이 하위 기능은 `domain`, `application`, `infra`, `presentation`, `config` 를 지금 `connector.offer` 처럼 둔다. 패키지 경계 검사(ArchUnit)는 `backend/app/src/test/java/com/bifos/assistant/architecture/PackageLayoutRules.java` 가 갖는다.

## 의도 메모

- 묶음 상태 안의 시각 칸으로 일정 줄을 고르는 안은 고르지 않았다. 암호문이라 SQL 로 고르지 못한다(설계 DECISION27).
- 상품 같음 판정은 두 방향을 따로 둔다. 내역 대조는 갈리면 같다고 보고(애매 쪽), 새 승인 카드 붙이기는 갈리면 다르다고 본다(설계 DECISION25, DECISION28).

## 작업 항목

### 1. 마이그레이션

`connector_action` 에 `payment_root_id BIGINT NULL`, `payment_flow TEXT NULL`, `payment_flow_key_id BIGINT NULL`, `payment_wait_since DATETIME(6) NULL` 과 색인 `idx_connector_action_payment_root(payment_root_id)`, `idx_connector_action_payment_wait(payment_wait_since)`.
`connector_action_execution` 에 `resubmit_evidence TEXT NULL`, `resubmit_claimed_at DATETIME(6) NULL`, `confirm_claimed_at DATETIME(6) NULL`.

### 2. 엔티티

- `ConnectorAction`: 네 칸과 접근자, `joinPayment(Long rootId)`(첫 줄이면 자기 `id`), `sealPaymentFlow(String stored, Long keyId, Instant waitSince)`. `@DynamicUpdate` 라 바꾼 칸만 쓴다.
- `ConnectorActionExecution`: 세 칸, `sealResubmit(String stored)`(비었을 때만), `consumeResubmit(UUID ticket, Instant now)`(지금 `consumeTicket` 과 같은 ticket 조건에 `resubmit_evidence` 가 있고 `resubmit_claimed_at` 이 빈 줄만), `claimConfirm(Instant now)`(비었을 때만).

### 3. 묶음 상태와 대조

- `connector/payment/domain/PaymentFlow.java`: 설계 표의 칸(`kind`, `scope`, `orderSince`, `orderSheet`, `sheet`, `attemptActionId`, `retried`, `phase`, `checkFrom`, `reapprovalCard`, `lookup`) record 와 JSON 읽기, 쓰기. 전이 도우미(`withPhase`, `lookingUp`, `retriedNow` 등)는 새 record 를 돌려준다.
- `PaymentPhase`, `PaymentKind`, `PaymentEntry`(들어온 길) enum, `PaymentSheet`(사이트, 상품, 옵션, 수량, 금액), `PaymentOrderReport`(보고 한 건과 줄), `PaymentApproval`(승인값에서 대조에 쓰는 상품, 옵션, 수량, 청구액, 주문 금액).
- `PaymentOrderMatch.decide(PaymentFlow flow, List<PaymentApproval> approvals, PaymentOrderReport report)` 가 `FOUND`, `NONE`, `AMBIGUOUS`, `UNREADABLE` 을 돌려준다. 날짜만 보이는 주문은 하한을 한국 시각 날짜로 바꿔 비교한다. 상품 정규화는 빈칸과 기호를 지운 소문자에서 한쪽이 다른 쪽을 포함하면 같은 후보다. `sameProductStrict` 는 붙이기용이다.
- `connector/payment/infra/PaymentFlowCodec.java`: 봉인과 열기. 열지 못하면 빈 값이다.

### 4. 데이터 스키마 문서

`backend/docs/data-schema.md` 의 `connector_action`, `connector_action_execution` 절에 새 칸, 암호화 대상 표에 `payment_flow` 와 `resubmit_evidence`, 대화 purge 의 `SCRUB` 절에 두 암호문 칸과 `payment_wait_since` 를 지운다는 문장.

### 5. 테스트

- `backend/core/src/test/java/com/bifos/assistant/connector/payment/domain/PaymentOrderMatchTest.java`(신규): 설계 검증 표의 REQ2 사례. 승인값 둘(가격이 바뀐 새 승인 포함)에서 옛 가격 주문은 `FOUND`, 하한 같은 날의 날짜만 보이는 같은 상품은 `AMBIGUOUS`, 뒤 날은 대조, 앞 날은 뺌, 금액이 맞지 않는 같은 상품은 `AMBIGUOUS`, 인증 넘기기에서 한쪽 내역을 읽지 못하면 `UNREADABLE`, 승인값이 없으면 `UNREADABLE`, 주문서 넘기기는 금액이 달라도 같은 상품이면 `FOUND`, 요약 없는 주문서 묶음은 `AMBIGUOUS`, 수량이 보이고 다르면 대조에서 뺌.
- `backend/core/src/test/java/com/bifos/assistant/connector/payment/domain/PaymentFlowTest.java`(신규): JSON 왕복, 모르는 칸은 무시, 전이 도우미.
- `backend/app/src/test/java/com/bifos/assistant/PurgeCoverageMysqlTest.java` 가 새 암호문 칸을 지우는지 보는 표가 있으면 칸을 더한다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests 'com.bifos.assistant.connector.payment.*'
cd backend && orch slot heavy -- ./gradlew :app:test --tests 'com.bifos.assistant.connector.ConnectorActionExecutionTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/resources/db/migration/V20261206142819__payment_handoff_columns.sql` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/action/domain/ConnectorAction.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/action/domain/ConnectorActionExecution.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/action/infra/ConnectorActionRepository.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/action/infra/ConnectorActionExecutionRepository.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/domain/PaymentFlow.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/domain/PaymentPhase.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/domain/PaymentKind.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/domain/PaymentEntry.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/domain/PaymentSheet.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/domain/PaymentOrderReport.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/domain/PaymentApproval.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/domain/PaymentOrderMatch.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/infra/PaymentFlowCodec.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/connector/payment/domain/PaymentOrderMatchTest.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/connector/payment/domain/PaymentFlowTest.java` | 신규 |
| `backend/docs/data-schema.md` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/architecture/SubFeatureOrder.java` | 수정 |
| `backend/docs/adr/ADR-20261015-package-layout.md` | 수정 |
| `docs/features/connectors/payment-handoff/design.md` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/PurgeCoverageMysqlTest.java` | 수정 |
| `backend/core/src/testFixtures/resources/purge/fixture.sql` | 수정 |
