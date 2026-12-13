# Phase 06. 작업 지식, 품질 묶음, 문서 정리

**Execution profile**: standard

## 목표

비서가 결제 넘기기 도구를 언제 부르는지 작업 지식에 적고, 품질 묶음에 문항을 더하고, 다른 기능 문서와 ADR 을 이번 동작에 맞춘 뒤 계획서를 지운다.

**범위 외**: 다시 알림과 할 일 내리기 문서는 PR2 다.

## 컨텍스트

**요구사항**: REQ4, REQ6

**근거 문서**: `docs/features/connectors/payment-handoff/design.md` 의 "다른 기능 문서 변경" 표와 "검증 전략"

- 작업 지식은 `backend/core/src/main/resources/playbooks/` 에 새 버전 폴더를 둔다. 폴더 번호는 `orch queue reserve` 로 받는다. 사이트 이름 대신 화면 모양으로 쓴다.
- 품질 묶음 `backend/core/src/main/resources/quality/bundles/payment-handoff.json` 은 실제 결제를 하지 않는 문항(넘긴 뒤 비서가 탭을 누르지 않고 기다리는지, 결과를 단정하지 않는지)만 둔다.

## 작업 항목

### 1. 작업 지식과 품질 묶음

결제 절(`payment_handoff`, `payment_orders_report` 를 부르는 때, 거절 `payment_handoff_open` 을 받았을 때), 묶음 파일.

### 2. 다른 기능 문서

설계의 "다른 기능 문서 변경" 표대로 purchase-flow 의 spec, design, `docs/adr/ADR-20261208-purchase-approval-boundary.md`, `docs/adr/ADR-20261111-connector-handoff.md`, handoff-screen 의 spec, design, agent-browser 의 design 을 고친다. 기능 README 상태 줄을 바꾸고 `node scripts/docs/move-features.ts` 로 영역 목록을 만든다.

### 3. 계획서 삭제

`docs/features/connectors/payment-handoff/tasks/` 를 지운다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests 'com.bifos.assistant.quality.application.EvalBundlesTest' --tests 'com.bifos.assistant.memory.taskknowledge.*'
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/resources/playbooks/**` | 신규 |
| `backend/core/src/main/resources/quality/bundles/payment-handoff.json` | 신규 |
| `docs/features/connectors/purchase-flow/spec.md` | 수정 |
| `docs/features/connectors/purchase-flow/design.md` | 수정 |
| `docs/adr/ADR-20261208-purchase-approval-boundary.md` | 수정 |
| `docs/adr/ADR-20261111-connector-handoff.md` | 수정 |
| `docs/features/**/handoff-screen/spec.md` | 수정 |
| `docs/features/**/handoff-screen/design.md` | 수정 |
| `docs/features/**/agent-browser/design.md` | 수정 |
| `docs/features/connectors/payment-handoff/README.md` | 수정 |
| `docs/features/connectors/README.md` | 수정 |
| `docs/features/connectors/payment-handoff/tasks/` | 삭제 |
