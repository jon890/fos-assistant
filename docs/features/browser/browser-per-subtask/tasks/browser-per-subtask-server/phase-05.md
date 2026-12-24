# Phase 05. 구매는 한 번에 하나만 제출하기

**Execution profile**: deep

## 목표

여러 일이 동시에 구매해도 제출은 사용자마다 한 번에 하나만 나가고, 승인과 본인 정보는 그 일의 브라우저에서만 쓴다.

**범위 외**: 사람이 하는 인증과 재시도 조건은 바꾸지 않는다.

## 컨텍스트

지금은 브라우저가 사용자마다 하나라 제출이 겹치지 않는다. 자리가 여럿이면 이 보장이 사라진다. 제출은 `PurchasePaymentExecutions` 와 `PaymentSubmissions` 가 하고 승인 범위는 `BrowserPurchaseGrant` 가 확인한다.

**요구사항**: REQ2, REQ7

**근거 문서**: `docs/features/browser/browser-per-subtask/spec.md`, `docs/features/browser/browser-per-subtask/design.md`

## 의도 메모

- 응답을 잃은 주문은 자동으로 다시 제출하지 않는다.
- 외부 응답을 기다리는 동안 DB 잠금을 쥐지 않는다.

## 작업 항목

### 1. 제출 중 확인

`app_user` 줄을 잠근 뒤 같은 사용자의 제출 중인 다른 시도가 없을 때만 시작한다. 있으면 기존 대기 경로에서 다시 본다.

### 2. 결과 기록

호출이 끊기면 결과 미확인으로 바꾸고 그 주문만 다시 제출하지 못하게 한다. 늦은 응답은 시도 식별자를 대조한다.

### 3. 승인 범위

승인과 결제 결정은 원래 일의 브라우저에서 실행한다. 화면을 본 뒤 브라우저가 새로 켜졌으면 거절한다.

### 4. 모든 사이트에서 로그아웃

제출 중이거나 결제 인증 중인 자리가 있으면 어느 자리도 끄지 않는다.

### 5. 테스트

`PurchasePaymentExecutionsTest` 에서 두 일의 동시 제출, 응답 유실 뒤 재제출 거절을 본다.

## 검증

```bash
orch slot heavy -- ./backend/gradlew -p backend :core:test --tests 'com.bifos.assistant.connector.payment.*' --tests 'com.bifos.assistant.connector.offer.*' --tests 'com.bifos.assistant.mcp.browser.*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/connector/**/*.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/browser/application/*.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/*.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/connector/**/*.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/browser/**/*.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/**/*.java` | 수정 |
