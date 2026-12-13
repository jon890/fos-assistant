# Phase 05. 기다리는 묶음의 시간 제한, 기동 정리, 배포 종료

**Execution profile**: standard

## 목표

비서나 서버를 기다리는 묶음이 보고를 받지 못해도 남지 않게 1분마다 시간 제한을 걸고, 재시작 뒤 남은 확인을 다시 누르지 않고 정리하며, 무중단 배포의 받지 않기와 끊길 일 세기에 결제 확인을 넣는다.

**범위 외**: "지금 하기" 로 이어 간 묶음의 `DEFERRED` 되돌리기는 PR2 다.

## 컨텍스트

**요구사항**: REQ1, REQ2, REQ3 (끝까지 묶음이 닫히는 것)

**근거 문서**: `docs/features/connectors/payment-handoff/design.md` 의 "실패와 일관성" 과 기동 정리 표, "새 승인 카드를 묶음에 붙이는 길" 의 끝(카드가 붙은 뒤), 설계 DECISION13, DECISION22, DECISION27, DECISION30

- `PaymentWaitLimits` 는 지금 `ConnectorActionExpirer` 처럼 1분마다 돈다. `payment_wait_since` 가 `wait-limit`(설정 `assistant.payment-handoff.wait-limit`, 기본 10분)보다 앞선 첫 줄을 골라 풀어 읽고, `LOOKUP`, `WRAPPING`, `REOPENING`, 카드 전 `REAPPROVING` 은 결과 모름, 카드 뒤 `REAPPROVING` 은 `reapprovalEnded(FINAL)`, `CHECKING` 과 `RESUBMITTING` 은 건너뛴다.
- 기동 정리는 애플리케이션 준비 사건에서 한 번 돈다. 표대로 `CHECKING`+`OPEN` 은 `HANDED`, `CHECKING`+`FINISH`, `WRAPPING`, `LOOKUP`, `REOPENING`, `RESUBMITTING` 은 결과 모름, `REAPPROVING` 은 그대로다.
- 배포: 열기와 마침 단추는 `DeployIntake.admitFollowUp()` 로 입장권을 받는다. 받지 못하면 열기는 판단하지 않고 `HANDED` 로 두고, 결제 마침 단추는 카드를 닫지 않고 409 다. `InterruptibleWork` 구현 `PaymentInterruptibleWork` 가 서버가 쥔 확인(`CHECKING`, `RESUBMITTING`, 판단 중인 `WRAPPING`) 수를 낸다. 판단 실행기는 종료 대기(20초 안)를 켠다.

## 작업 항목

### 1. 시간 제한 일정과 기동 정리

`connector/payment/application/PaymentWaitLimits.java`, `PaymentStartupSweep.java`. 저장소 조회는 앞 phase 가 더한 `findPaymentRootsWaitingBefore(before)` 와 `findWaitingPaymentRoots()` 를 쓴다.

### 2. 배포 종료

`PaymentInterruptibleWork.java`, `PaymentFlows.view` 와 `finish` 의 입장권, 실행기 종료 대기.

### 3. 무중단 배포 설계 문서

`docs/features/platform/zero-downtime-deploy/design.md` 의 "끊길 일" 표에 결제 확인, 갈래 표에 결제의 열기 신호와 마침 단추.

### 4. 테스트

`backend/app/src/test/java/com/bifos/assistant/connector/approval/application/PaymentWaitLimitsTest.java`(신규, 고정 시계): 카드 전 `REAPPROVING` 과 `LOOKUP` 이 10분 뒤 결과 모름, 카드 뒤 `REAPPROVING` 은 카드 만료 뒤 10분에 `STOPPED`, 승인 줄이 `EXECUTING` 이면 닫지 않음, `CHECKING` 과 `RESUBMITTING` 을 건너뜀, 기다리는 상태를 나간 묶음은 고르지 않음. 기동 정리 표의 각 줄과 다시 누르지 않음. 받지 않기 뒤 열기와 마침 단추가 확인을 시작하지 않음, 진행 중인 확인이 끊길 일로 세어짐.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :app:test --tests 'com.bifos.assistant.connector.approval.application.Payment*' --tests 'com.bifos.assistant.deploy.*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/application/PaymentWaitLimits.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/application/PaymentStartupSweep.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/application/PaymentInterruptibleWork.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/application/PaymentFlows.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/payment/application/PaymentJudgeExecutor.java` | 수정 |
| `docs/features/connectors/payment-handoff/design.md` | 수정 |
| `docs/features/platform/zero-downtime-deploy/design.md` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/connector/approval/application/PaymentWaitLimitsTest.java` | 신규 |
