# Phase 03. 다시 누르기, 다시 열기, 새 승인 카드 연결, 인증 기다림 끝의 묶음 닫기

**Execution profile**: standard

## 목표

내역에 그 주문이 없을 때 인증 넘기기는 같은 승인으로 결제 단추를 한 번 더 누르고, 주문서 넘기기는 비서에게 주문서를 다시 맞춰 넘기게 하고, 30분이 지난 인증 넘기기는 새 승인 카드를 같은 묶음에 붙인다.
승인 줄이 묶음 밖에서 끝나도 묶음이 남지 않게 hook 을 둔다.

**범위 외**: 확정 단추 claim 의 사용은 phase 04, 카드 만료 뒤 일정과 기동 정리는 phase 05 다.

## 컨텍스트

**요구사항**: REQ2, REQ3

**근거 문서**: `docs/features/connectors/payment-handoff/design.md` 의 "다시 누르기와 다시 열기", "두 경계", "새 승인 카드를 묶음에 붙이는 길", "인증 기다림이 묶음 밖에서 끝날 때", "두 번째 인증 넘기기의 수명", 설계 DECISION17, DECISION18, DECISION20, DECISION22, DECISION24~26, DECISION28, DECISION30, DECISION32

- 포트 `PaymentSubmission.submit(rootId, approvalActionId)` 와 `confirm(rootId, approvalActionId, target)` 은 이름과 인자를 설계 그대로 둔다(쇼핑 주문 전환 작업이 같은 포트를 부른다). 이 phase 는 `submit` 을 구현하고 `confirm` 은 phase 04 가 구현한다.
- 다시 준비는 지금 `CheckoutDrafts.refresh` 처럼 플러그인 준비 도구를 `stage: READ` 와 상품 탭으로 한 번 부르고 `CheckoutSheetReader.readSheet` 로 새 주문서를 읽는다. 처음 승인과 같은 포인트 방식과 카드(`cardRef`)로 새 증거를 만든다.
- 두 번째 claim 은 `ConnectorExecutionTicket.issue`, `ConnectorExecutionCurrent.validateLocked` 가 내는 스냅숏, `ConnectorExecutionClaims.claim` 의 해시와 증거 대조, 소비 칸을 함께 `resubmit_evidence` 기준으로 바꾼다. 셋 중 하나만 바꾸면 늘 거절되거나 처음 증거로 통과한다.
- `PurchasePaymentOutcome.settle` 은 고치지 않는다. 두 번째 시도의 줄은 `consumed_at` 이 남아 있어 완료와 `AUTH_REQUIRED` 가 아니면 결과 모름이다. 테스트로 고정한다.
- 두 번째 `AUTH_REQUIRED` 는 새 30분을 받는다. `ConnectorAction.awaitHuman` 에 처음부터 다시 세는 변형(`awaitHumanAgain`)을 두고 다시 누르기 결과 처리에서만 쓴다.
- 새 승인 카드 연결: `CheckoutDraft` 에 `paymentRootId` 칸(옛 준비값은 null), `CheckoutDrafts.prepareLocked` 가 준비값을 처음 만들 때 `PaymentFlows.reapproving(userId, scope, product)` 를 묻는다. `PurchasePaymentExecutions.approved` 가 승인 줄을 만들 때 묶음이 `REAPPROVING` 일 때만 옮긴다. `CheckoutDrafts.decide` 의 그만두기, 직접 결제, 화면 넘어감과 승인 결제의 끝(`execute` 의 `settle` 뒤, 인증 뒤 확인, `ConnectorActionLifecycle.settleAll` 의 두 분기 뒤)에서 `PaymentFlows.reapprovalEnded(rootId, why)` 를 부른다.
- 인증 기다림 끝: `ConnectorApprovalResume.endLocked` 의 인증 분기에서 `endAuthentication` 다음 `PaymentFlows.authenticationEnded(rootId, approvalActionId)` 를 부른다. 한 번도 열지 않은 넘기기의 할 일 내리기는 PR2 다.
- 의존 방향: `connector.offer` 와 `connector.approval` 이 `connector.payment` 를 부른다. 같은 최상위 `connector` 안의 하위 기능끼리 부르는 규칙은 `docs/code-rules/rule-84.md` 와 ArchUnit 이 정한다. 순환이 생기면 `connector.payment` 쪽에 포트를 두고 구현을 반대쪽에 둔다.

## 의도 메모

- `consumed_at` 을 비우고 다시 쓰는 안은 고르지 않았다. 하한과 다른 승인 줄의 제출 막기가 깨진다(설계 DECISION17).
- 처음 증거로 다시 누르는 안은 고르지 않았다. 만료와 내역 읽기를 거친 탭은 문서 지문이 바뀐다(설계 DECISION18).

## 작업 항목

다시 연 화면이 또 만료되면 "결제 화면이 다시 만료됐어요" 를 알리고 묶음을 `DEFERRED` 로 둔다(phase 02 의 내역 결과 표에 이 줄을 더한다).


### 1. `PaymentSubmission` 과 지금 구현

`connector/payment/application/port/PaymentSubmission.java` 와 `connector/payment/application/PaymentSubmissions.java`(구현). 봉인 단계 조건과 결과 처리는 설계 "다시 누르기" 1~4 그대로다.

### 2. 두 번째 claim

`ConnectorExecutionSnapshot` 에 `withPayment(String raw)`(새 실행 인자와 해시), `ConnectorExecutionCurrent.validateLocked` 가 `resubmit_evidence` 를 열어 그 스냅숏을 돌려줌, `ConnectorExecutionClaims` 가 `consumeResubmit` 으로 소비, `conflicts.requireUnsubmitted` 를 새 증거의 의도 키로 봄.

### 3. 다시 열기

`PaymentFlows` 가 `REOPENING` 에서 이어 가기로 다시 맞춰 넘기라고 지시하고, 새 `payment_handoff` 가 오면 앞 넘기기를 `SUPERSEDED` 로 닫고 같은 묶음에 붙이며 `orderSheet` 와 다른 점을 도구 결과로 돌려준다. 새 줄의 `handoff_note` 에 "결제 화면이 만료돼 새로 띄웠어요" 를 봉인해 적는다. 닫힘 까닭 `SUPERSEDED` 가 없으면 `HandoffOutcome` 에 더한다.

### 4. 새 승인 카드와 hook

위 컨텍스트의 자리마다 부른다. `reapprovalEnded` 의 표는 설계 그대로다.

### 5. 테스트

- `backend/app/src/test/java/com/bifos/assistant/connector/payment/PaymentResubmitTest.java`(신규): 다시 누르기 상태 전이(`WAITING` 에서 `EXECUTING`, `consumed_at` 유지, `resubmit_claimed_at`), 승인값과 다른 새 증거 거절과 결과 모름, 30분 지난 승인 줄 거절, 두 번째 다시 누르기 거절, 두 번째 claim 이 새 증거로 통과하고 처음 증거로 거절, 두 번째 시도의 소비 전 실패(금액 바뀜, 옵션 단계, 그 밖의 멈춤)가 결과 모름과 탭 확인이고 "직접 마치세요" 가 없음, 첫 시도의 소비 전 실패는 그대로 "직접 마치세요", 두 번째 인증 넘기기의 새 30분.
- `backend/app/src/test/java/com/bifos/assistant/connector/payment/PaymentReapprovalTest.java`(신규): 같은 범위와 같은 상품일 때만 붙음, 다른 상품과 갈리는 상품과 범위 밖은 붙지 않음, 한 묶음에 두 번째 준비값이 붙지 않음, 끝난 묶음을 가리키는 준비값의 승인은 묶음 없는 승인, 카드 붙을 때 `payment_wait_since` 가 카드 만료 시각, 그만두기와 직접 결제와 화면 넘어감이 `STOPPED`, 승인 결제의 완료와 결과 모름, 금액이 바뀐 실패는 닫지 않고 다시 승인하면 같은 묶음, 그 밖의 소비 전 실패는 바로 `STOPPED`, 그 "직접 마치세요" 넘기기는 묶음을 `HANDED` 로 바꾸지 않음, `markStale` 이 닫은 승인 줄의 묶음.
- 같은 파일 또는 `PaymentFlowsTest` 에 인증 기다림 끝 hook: 수명 일정(`endStale`, 고정 시계 30분 뒤와 브라우저 꺼짐)이 `HANDED` 묶음을 결과 모름으로 닫고 "다시 찾기" 보고로 다시 열림, 앞 시도의 줄이나 `HANDED` 가 아닌 묶음은 그대로.
- 주문서 다시 열기: 다시 열기 한 번, 새 `payment_handoff` 의 요약이 처음과 다르면 다른 점을 도구 결과로 돌려줌, 다시 연 화면이 또 만료되면 "결제 화면이 다시 만료됐어요" 를 알리고 묶음을 `DEFERRED` 로 둠(실제 할 일은 PR2), 애매하면 지금 화면을 "주문 내역을 먼저 확인해 주세요" 와 함께 넘김.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests 'com.bifos.assistant.connector.*'
cd backend && orch slot heavy -- ./gradlew :app:test --tests 'com.bifos.assistant.connector.payment.*' --tests 'com.bifos.assistant.connector.ConnectorExecutionClaimTest' --tests 'com.bifos.assistant.connector.approval.application.ProductOffersTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/application/port/PaymentSubmission.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/application/PaymentSubmissions.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/application/PaymentFlows.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/approval/application/PurchasePaymentExecutions.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorApprovalResume.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorActionLifecycle.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/financial/application/ConnectorExecutionSnapshot.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/financial/application/ConnectorExecutionCurrent.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/financial/application/ConnectorExecutionClaims.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/action/domain/ConnectorAction.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/action/domain/type/HandoffOutcome.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/dto/CheckoutDraft.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/offer/application/CheckoutDrafts.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/connector/payment/PaymentResubmitTest.java` | 신규 |
| `backend/app/src/test/java/com/bifos/assistant/connector/payment/PaymentReapprovalTest.java` | 신규 |
| `backend/app/src/test/java/com/bifos/assistant/connector/payment/PaymentFlowsTest.java` | 수정 |
